import { z } from "zod";

export const PresetLogoIdSchema = z.enum([
  "deepseek",
  "openai",
  "openrouter",
  "opencode",
  "gemini",
  "gateway",
  "taseo",
  "qwen",
  "zhipu",
  "moonshot",
  "minimax",
  "volcengine",
  "siliconflow",
  "xai",
  "mistral",
  "groq",
  "ollama",
]);
export type PresetLogoId = z.infer<typeof PresetLogoIdSchema>;

export const KeyLogoConfigSchema = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("preset"),
    presetLogo: PresetLogoIdSchema,
  }),
  z.object({
    kind: z.literal("badge"),
    text: z.string().trim().min(1).max(3),
    color: z.string().regex(/^#[0-9a-fA-F]{6}$/),
  }),
  z.object({
    kind: z.literal("svg"),
    svg: z.string().trim().min(10).max(8192),
  }),
]);
export type KeyLogoConfig = z.infer<typeof KeyLogoConfigSchema>;

/**
 * Taseo brand logo converted directly from android/app/src/main/res/drawable/ic_taseo_mark.xml.
 * Pure inline SVG with no scripts, styles, or external hrefs (passes Paseo's findSvgIconProblem).
 */
export const TASEO_LOGO_SVG =
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="48" height="48">' +
  '<rect x="0" y="0" width="48" height="48" rx="12" fill="#111318"/>' +
  '<path d="M12.047,15.035C12.545,14.827 13.043,14.618 13.541,14.425C14.039,14.233 14.537,14.056 15.035,13.908C15.533,13.761 16.031,13.643 16.529,13.563C17.027,13.483 17.525,13.441 18.023,13.441C18.521,13.441 19.020,13.483 19.518,13.563C20.016,13.643 20.514,13.761 21.012,13.908C21.510,14.056 22.008,14.233 22.506,14.425C23.004,14.618 23.502,14.827 24.000,15.035C24.498,15.244 24.996,15.452 25.494,15.645C25.992,15.838 26.490,16.015 26.988,16.162C27.486,16.310 27.984,16.428 28.482,16.508C28.980,16.587 29.479,16.629 29.977,16.629C30.475,16.629 30.973,16.587 31.471,16.508C31.969,16.428 32.467,16.310 32.965,16.162C33.463,16.015 33.961,15.838 34.459,15.645C34.957,15.452 35.455,15.244 35.953,15.035" fill="none" stroke="#FFFFFF" stroke-width="4.312" stroke-linecap="round" stroke-linejoin="round"/>' +
  '<path d="M23.181,28.360C27.527,30.338 31.873,30.568 36.219,23.299" fill="none" stroke="#FFA500" stroke-width="4.312" stroke-linecap="round" stroke-linejoin="round"/>' +
  '<path d="M29.069,16.584L21.105,32.513C20.935,32.853 20.724,33.173 20.478,33.463C20.232,33.754 19.952,34.015 19.645,34.239C19.337,34.463 19.003,34.650 18.652,34.795C18.300,34.940 17.931,35.043 17.555,35.101C17.179,35.158 16.797,35.171 16.418,35.139C16.039,35.106 15.664,35.028 15.303,34.907C14.943,34.785 14.597,34.621 14.276,34.418C13.954,34.215 13.657,33.973 13.392,33.700C13.128,33.427 12.896,33.122 12.704,32.794C12.511,32.466 12.358,32.115 12.249,31.750C12.140,31.386 12.074,31.009 12.054,30.629C12.033,30.249 12.059,29.867 12.129,29.493C12.199,29.120 12.314,28.754 12.470,28.408C12.627,28.061 12.825,27.733 13.059,27.433C13.293,27.134 13.563,26.862 13.861,26.626C14.159,26.390 14.486,26.190 14.831,26.031C15.177,25.872 15.541,25.755 15.915,25.682C16.288,25.609 16.670,25.581 17.050,25.599C17.430,25.617 17.807,25.680 18.172,25.787C18.537,25.894 18.889,26.044 19.219,26.234C20.539,26.997 21.860,27.759 23.181,28.360" fill="none" stroke="#FFFFFF" stroke-width="4.312" stroke-linecap="round" stroke-linejoin="round"/>' +
  "</svg>";

export interface PresetLogoSpec {
  id: PresetLogoId;
  label: string;
  svg: string;
}

// Marks share a 28 × 28 safe area. Keep each tile self-contained when repeated in one WebView.
function logoTile(color: string, mark: string): string {
  return (
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="48" height="48">' +
    `<rect width="48" height="48" rx="12" fill="${color}"/>` +
    mark +
    "</svg>"
  );
}

// Rotate local coordinates about (24, 24), rounding only the final SVG coordinates.
function rotatedPoint(angle: number, x: number, y = 0): string {
  const cos = Math.cos(angle);
  const sin = Math.sin(angle);
  return `${(24 + x * cos - y * sin).toFixed(2)} ${(24 + x * sin + y * cos).toFixed(2)}`;
}

function openAiKnot(): string {
  const turns = Array.from({ length: 6 }, (_, i) => (i * Math.PI) / 3);
  // The 7.15 and 5.2 radii leave a 1.95-wide ribbon. Cut all six slots in one fill.
  const tips = turns.map((angle) => rotatedPoint(angle, 3.38, -11.83));
  const outline = `M${tips[5]}` + tips.map((tip) => `A7.15 7.15 0 0 1 ${tip}`).join("") + "Z";
  const slots = turns
    .map(
      (angle) =>
        `M${rotatedPoint(angle, -6.9, -6.8)}A5.2 5.2 0 0 1 ${rotatedPoint(angle, 1.36, -11)}` +
        `L${rotatedPoint(angle, -4.75, -7.48)}L${rotatedPoint(angle, -4.75, 0.49)}` +
        `L${rotatedPoint(angle, -6.9, -0.75)}Z`,
    )
    .join("");
  const hexagon = turns.map((angle) => rotatedPoint(angle, 0, -5.6 / Math.sqrt(3))).join("L");
  return `<path fill="#FFFFFF" fill-rule="evenodd" d="${outline}${slots}M${hexagon}Z"/>`;
}

export const PRESET_LOGOS: readonly PresetLogoSpec[] = [
  {
    id: "deepseek",
    label: "DeepSeek",
    svg: logoTile(
      "#4D6BFE",
      '<path fill="#FFFFFF" d="M10 21C10 17.2 12.9 15 16.4 15C24 15 26.05 25.3 31.6 22.35' +
        'C29.25 21.35 28.05 19.2 28.35 16.15C30.2 17.4 31.65 16.65 33.1 18.6' +
        'C33.4 15.45 35.85 14.1 38 13.8C36.95 16.6 38 20.6 34.95 22.25' +
        'C34.35 26 32.7 29.1 29.75 31.25L32.3 34.1C29.6 34.15 27.9 34.15 26.2 33.05' +
        'C17.8 35.9 10 28 10 21Z"/>' +
        '<path fill="#4D6BFE" d="M10 20.4C12.8 26.4 18.9 24 23.3 31C16.2 30.4 11.5 26.35 10 20.4Z"/>' +
        '<circle cx="16.5" cy="20.9" r="1.5" fill="#4D6BFE"/>',
    ),
  },
  {
    id: "openai",
    label: "OpenAI",
    svg: logoTile("#10A37F", openAiKnot()),
  },
  {
    id: "openrouter",
    label: "OpenRouter",
    svg: logoTile(
      "#5B5CE6",
      '<path fill="#FFFFFF" d="M14 22H16C20 22 21 14 28 14H29.5V10.5L37 16L29.5 21.5V18H28' +
        'C24 18 23.9 22.05 20.4 24C23.9 25.95 24 30 28 30H29.5V26.5L37 32L29.5 37.5V34H28' +
        'C21 34 20 26 16 26H14Z"/>' +
        '<circle cx="13.75" cy="24" r="3.75" fill="#FFFFFF"/>',
    ),
  },
  {
    id: "opencode",
    label: "OpenCode",
    // The two frames and core have side lengths 10φ², 10φ and 10.
    svg: logoTile(
      "#18181B",
      '<path fill="#FFFFFF" fill-rule="evenodd" d="M10.91 10.91H37.09V37.09H10.91ZM14 14H34V34H14Z"/>' +
        '<path fill="#FFFFFF" fill-opacity="0.5" fill-rule="evenodd" ' +
        'd="M15.91 15.91H32.09V32.09H15.91ZM17.82 17.82H30.18V30.18H17.82Z"/>' +
        '<rect x="19" y="19" width="10" height="10" fill="#F97316"/>',
    ),
  },
  {
    id: "gemini",
    label: "Gemini",
    // The companion star has radius 13 / φ².
    svg: logoTile(
      "#1A73E8",
      '<path fill="#FFFFFF" d="M23 12C23.55 19.4 28.6 24.45 36 25C28.6 25.55 23.55 30.6 23 38' +
        'C22.45 30.6 17.4 25.55 10 25C17.4 24.45 22.45 19.4 23 12Z' +
        'M33.03 10C33.24 12.83 35.17 14.76 38 14.97C35.17 15.18 33.24 17.11 33.03 19.94' +
        'C32.82 17.11 30.89 15.18 28.06 14.97C30.89 14.76 32.82 12.83 33.03 10Z"/>',
    ),
  },
  {
    id: "gateway",
    label: "Gateway",
    svg: logoTile(
      "#0F766E",
      '<path fill="#FFFFFF" fill-opacity="0.7" fill-rule="evenodd" ' +
        'd="M24 12L34.83 18.25V30.75L24 37L13.17 30.75V18.25Z' +
        'M24 15L32.23 19.75V29.25L24 34L15.77 29.25V19.75Z"/>' +
        '<path fill="#FFFFFF" d="M22.5 13.5H25.5V23.63L34.28 28.7L32.78 31.3L24 26.23L15.22 31.3L13.72 28.7L22.5 23.63Z"/>' +
        '<circle cx="24" cy="13.5" r="3.5" fill="#FFFFFF"/>' +
        '<circle cx="14.47" cy="30" r="3.5" fill="#FFFFFF"/>' +
        '<circle cx="33.53" cy="30" r="3.5" fill="#FFFFFF"/>' +
        '<circle cx="24" cy="24.5" r="4" fill="#0F766E" stroke="#FFFFFF" stroke-width="2.6"/>',
    ),
  },
  {
    id: "taseo",
    label: "Taseo",
    svg: TASEO_LOGO_SVG,
  },
  {
    id: "qwen",
    label: "Qwen",
    svg: logoTile(
      "#615CED",
      '<path fill="#FFFFFF" d="M24 10L28.04 17H36.12L31.07 25.75H27.03L30.06 20.5H26.02L21.98 13.5Z' +
        'M36.12 31H28.04L24 38L18.95 29.25L20.97 25.75L24 31L26.02 27.5H34.1Z' +
        'M11.88 31L15.92 24L11.88 17H21.98L24 20.5H17.94L19.96 24L15.92 31Z"/>',
    ),
  },
  {
    id: "zhipu",
    label: "Zhipu GLM",
    svg: logoTile(
      "#2563EB",
      '<path fill="#FFFFFF" fill-opacity="0.6" d="M11 12H36L31 18H11ZM12 36L17 30H37V36Z"/>' +
        '<path fill="#FFFFFF" d="M27.5 12H37L20.5 36H11Z"/>',
    ),
  },
  {
    id: "moonshot",
    label: "Kimi",
    svg: logoTile(
      "#111827",
      '<path fill="#FFFFFF" d="M24 10A13 13 0 1 0 38 24A9.92 9.92 0 0 1 24 10Z' +
        'M31 11.5Q31.75 16.25 36.5 17Q31.75 17.75 31 22.5Q30.25 17.75 25.5 17Q30.25 16.25 31 11.5Z"/>',
    ),
  },
  {
    id: "minimax",
    label: "MiniMax",
    svg: logoTile(
      "#E11D48",
      '<rect x="10" y="19" width="3" height="10" rx="1.5" fill="#FFFFFF"/>' +
        '<rect x="14.7" y="10.91" width="3.6" height="26.18" rx="1.8" fill="#FFFFFF"/>' +
        '<rect x="22" y="15.91" width="4" height="16.18" rx="2" fill="#FFFFFF"/>' +
        '<rect x="29.7" y="10.91" width="3.6" height="26.18" rx="1.8" fill="#FFFFFF"/>' +
        '<rect x="35" y="19" width="3" height="10" rx="1.5" fill="#FFFFFF"/>',
    ),
  },
  {
    id: "volcengine",
    label: "Volcengine Ark",
    svg: logoTile(
      "#1D4ED8",
      '<path fill="#FFFFFF" fill-opacity="0.72" d="M24 10L38 33.5H30L24 23.43Z"/>' +
        '<path fill="#FFFFFF" d="M24 10V23.43L18 33.5H10Z"/>' +
        '<path fill="#FFFFFF" fill-opacity="0.55" d="M24 27.25L27.72 33.5H20.28Z"/>',
    ),
  },
  {
    id: "siliconflow",
    label: "SiliconFlow",
    svg: logoTile(
      "#7C3AED",
      '<path fill="#FFFFFF" d="M10.6 26.4A13.58 13.58 0 0 1 36.3 18.4C24 12.1 21.1 26.4 10.6 26.4Z' +
        'M37.4 21.6A13.58 13.58 0 0 1 11.7 29.6C24 35.9 26.9 21.6 37.4 21.6Z"/>',
    ),
  },
  {
    id: "xai",
    label: "xAI / Grok",
    svg: logoTile(
      "#09090B",
      '<path fill="#FFFFFF" d="M12.86 31.65A13.5 13.5 0 0 1 31.65 12.86L28.25 15.25A9.75 9.75 0 0 0 15.25 28.25Z' +
        'M35.14 16.35A13.5 13.5 0 0 1 16.35 35.14L19.75 32.75A9.75 9.75 0 0 0 32.75 19.75Z' +
        'M38 10L26.6 25.5L10 38L21.4 22.5Z"/>',
    ),
  },
  {
    id: "mistral",
    label: "Mistral",
    // A 7 × 5 pixel grid. Overlap the color bands to avoid hairlines at fractional scales.
    svg: logoTile(
      "#18181B",
      '<path fill="#EF4444" d="M10 30H14V22H18V30H22V34H10ZM26 30H30V22H34V30H38V34H26Z"/>' +
        '<path fill="#FB923C" d="M14 14H22V18H26V14H34V26H30V22H26V26H22V22H18V26H14Z"/>' +
        '<path fill="#FACC15" d="M14 14H22V18H14ZM26 14H34V18H26Z"/>',
    ),
  },
  {
    id: "groq",
    label: "Groq",
    svg: logoTile(
      "#F55036",
      '<path fill="#FFFFFF" d="M35.9 17.13A13.75 13.75 0 1 0 37.75 24V22H25.5L22 26.5H32.65A9 9 0 1 1 31.79 19.5Z"/>',
    ),
  },
  {
    id: "ollama",
    label: "Ollama",
    svg: logoTile(
      "#18181B",
      '<path fill="#FFFFFF" d="M24 37.5C16 37.5 10.5 33 12.8 25.1Q11 21.7 14.7 19.6' +
        'C12.6 16 12.1 10 14.1 10C16.5 10 18.5 13 19 16.3Q19.3 14.3 21.2 14.8Q24 11.4 26.8 14.8' +
        'Q28.7 14.3 29 16.3C29.5 13 31.5 10 33.9 10C35.9 10 35.4 16 33.3 19.6' +
        'Q37 21.7 35.2 25.1C37.5 33 32 37.5 24 37.5Z"/>' +
        '<circle cx="18" cy="25" r="1.7" fill="#18181B"/>' +
        '<circle cx="30" cy="25" r="1.7" fill="#18181B"/>' +
        '<path fill="#18181B" d="M24 26.7C20.65 26.7 20.7 28.4 23 29.9Q23 31.1 21.25 31.3' +
        'C19.5 31.5 19.5 33.35 21.3 33.35Q23 33.35 24 32.1Q25 33.35 26.7 33.35' +
        'C28.5 33.35 28.5 31.5 26.75 31.3Q25 31.1 25 29.9C27.3 28.4 27.35 26.7 24 26.7Z"/>',
    ),
  },
] as const;

export const BADGE_COLOR_SWATCHES: readonly { id: string; label: string; hex: string }[] = [
  { id: "cobalt", label: "Cobalt", hex: "#2563EB" },
  { id: "emerald", label: "Emerald", hex: "#059669" },
  { id: "amber", label: "Amber", hex: "#D97706" },
  { id: "violet", label: "Violet", hex: "#7C3AED" },
  { id: "coral", label: "Coral", hex: "#E11D48" },
  { id: "slate", label: "Slate", hex: "#334155" },
] as const;

const PRESET_LOGO_MAP = new Map<PresetLogoId, string>(PRESET_LOGOS.map((item) => [item.id, item.svg]));

function escapeXml(input: string): string {
  return input
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

export function buildBadgeSvg(text: string, color: string): string {
  const clean = text.trim().slice(0, 3) || "API";
  const safeColor = /^#[0-9a-fA-F]{6}$/.test(color) ? color : "#2563EB";
  const fontSize = clean.length === 1 ? 22 : clean.length === 2 ? 17 : 13;
  return logoTile(
    safeColor,
    `<text x="24" y="25" text-anchor="middle" dominant-baseline="central" fill="#FFFFFF" font-family="sans-serif" font-weight="700" font-size="${fontSize}">${escapeXml(clean)}</text>`,
  );
}

export function resolveLogoSvg(logo: KeyLogoConfig): string {
  if (logo.kind === "preset") {
    return PRESET_LOGO_MAP.get(logo.presetLogo) ?? PRESET_LOGO_MAP.get("gateway")!;
  }
  if (logo.kind === "badge") {
    return buildBadgeSvg(logo.text, logo.color);
  }
  return logo.svg;
}
