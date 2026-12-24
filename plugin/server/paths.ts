import { createHash } from "node:crypto";
import { chmodSync, existsSync, lstatSync, mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import path from "node:path";

export const HOME_DIR = process.env.HOME || "/root";
export const PASEO_HOME = process.env.PASEO_HOME || path.join(HOME_DIR, ".paseo");
export const PASEO_CONFIG_PATH = path.join(PASEO_HOME, "config.json");
export const WORKSPACE_DIR = path.join(HOME_DIR, "workspace");
export const NPM_REGISTRY = process.env.TASEO_NPM_REGISTRY || "https://registry.npmmirror.com";

export const STANDARD_PATH_ENTRIES = [
  "/opt/node/bin",
  path.join(HOME_DIR, ".local", "bin"),
  path.join(HOME_DIR, ".opencode", "bin"),
  "/usr/local/sbin",
  "/usr/local/bin",
  "/usr/sbin",
  "/usr/bin",
  "/sbin",
  "/bin",
] as const;

export function buildStandardPath(existing?: string): string {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const dir of [...STANDARD_PATH_ENTRIES, ...(existing ? existing.split(":") : [])]) {
    const clean = dir.trim();
    if (!clean || seen.has(clean)) continue;
    seen.add(clean);
    out.push(clean);
  }
  return out.join(":");
}

export function standardChildEnv(extra: Record<string, string> = {}): Record<string, string> {
  const merged: Record<string, string> = {};
  for (const [k, v] of Object.entries(process.env)) {
    if (v !== undefined) merged[k] = v;
  }
  merged.HOME = HOME_DIR;
  merged.PASEO_HOME = PASEO_HOME;
  merged.PATH = buildStandardPath(process.env.PATH);
  merged.npm_config_registry = NPM_REGISTRY;
  merged.npm_config_maxsockets = "4";
  merged.npm_config_audit = "false";
  merged.npm_config_fund = "false";
  merged.npm_config_update_notifier = "false";
  for (const [k, v] of Object.entries(extra)) {
    merged[k] = v;
  }
  return merged;
}

export function sha256Text(text: string): string {
  return createHash("sha256").update(text, "utf8").digest("hex");
}

export function maskSecret(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if (trimmed.length <= 8) return "****";
  return `${trimmed.slice(0, 4)}...${trimmed.slice(-4)}`;
}

export function redactSecrets(text: string, extraSecrets: string[] = []): string {
  let out = text;
  const envSecrets = [
    process.env.PASEO_PASSWORD,
    process.env.DEEPSEEK_API_KEY,
    process.env.OPENAI_API_KEY,
    process.env.OPENROUTER_API_KEY,
    process.env.OPENCODE_API_KEY,
    ...extraSecrets,
  ];
  for (const s of envSecrets) {
    if (s && s.length >= 6) {
      out = out.split(s).join("<REDACTED>");
    }
  }
  out = out.replace(/\b(sk-[a-zA-Z0-9_-]{8,})\b/g, "sk-<REDACTED>");
  out = out.replace(/(Bearer\s+)[A-Za-z0-9._-]{10,}/gi, "$1<REDACTED>");
  return out;
}

export type StrictJsonReadResult =
  | { kind: "missing"; sha256: null }
  | { kind: "ok"; data: Record<string, unknown>; sha256: string }
  | { kind: "invalid"; message: string; msgCode: string; msgParams: Record<string, string> };

export function readJsonObjectStrict(filePath: string): StrictJsonReadResult {
  if (!existsSync(filePath)) return { kind: "missing", sha256: null };
  const file = path.basename(filePath);
  try {
    const raw = readFileSync(filePath, "utf8");
    const sha = sha256Text(raw);
    if (!raw.trim()) return { kind: "ok", data: {}, sha256: sha };
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return {
        kind: "invalid",
        message: `${file} top-level value is not a JSON object`,
        msgCode: "server.jsonNotObject",
        msgParams: { file },
      };
    }
    return { kind: "ok", data: parsed as Record<string, unknown>, sha256: sha };
  } catch (err) {
    const error = err instanceof Error ? err.message : String(err);
    return {
      kind: "invalid",
      message: `${file} could not be parsed as JSON (${error})`,
      msgCode: "server.jsonParseFailed",
      msgParams: { file, error },
    };
  }
}

export function writePrivateFileAtomic(
  filePath: string,
  content: string,
  expectedSha256?: string | null,
): { ok: true } | { ok: false; message: string; msgCode?: string; msgParams?: Record<string, string> } {
  try {
    if (existsSync(filePath) && lstatSync(filePath).isSymbolicLink()) {
      return {
        ok: false,
        message: `Refusing to overwrite symlink: ${filePath}`,
        msgCode: "server.refuseSymlink",
        msgParams: { path: filePath },
      };
    }
    if (expectedSha256 !== undefined) {
      const currentSha = existsSync(filePath) ? sha256Text(readFileSync(filePath, "utf8")) : null;
      if (currentSha !== expectedSha256) {
        const file = path.basename(filePath);
        return {
          ok: false,
          message: `${file} was modified by another process; refresh and try again`,
          msgCode: "server.fileModifiedExternally",
          msgParams: { file },
        };
      }
    }
    const dir = path.dirname(filePath);
    mkdirSync(dir, { recursive: true });
    const tmpPath = `${filePath}.taseo.${process.pid}.${Date.now()}.tmp`;
    writeFileSync(tmpPath, content, { mode: 0o600, encoding: "utf8" });
    chmodSync(tmpPath, 0o600);
    renameSync(tmpPath, filePath);
    return { ok: true };
  } catch (err) {
    return { ok: false, message: err instanceof Error ? err.message : String(err) };
  }
}
