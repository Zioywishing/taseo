import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const entry = fileURLToPath(new URL("../server/taseo.mjs", import.meta.url));
function fixture(t, options = {}) {
  const dir = mkdtempSync(join(tmpdir(), "taseo-test-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  writeFileSync(join(dir, "mcp.json"), JSON.stringify({ hostId: "run", base: "read", ...options }));
  function rpc(method, params) {
    const input = JSON.stringify({ jsonrpc: "2.0", id: 1, method, params }) + "\n";
    return JSON.parse(execFileSync(process.execPath, [entry, dir, "run", "agent", dir], {
      input, encoding: "utf8", timeout: 5000,
    })).result;
  }
  function help(topic) {
    const response = rpc("tools/call", { name: "help", arguments: { topic } });
    return JSON.parse(response.content[0].text);
  }
  return { dir, rpc, help, tools: () => rpc("tools/list").tools };
}

test("default catalog is compact and detailed instructions are on demand", t => {
  const { rpc, help, tools } = fixture(t);
  assert.equal(rpc("initialize", {}).instructions, undefined);
  const list = tools();
  assert.deepEqual(list.map(x => x.name), ["help", "list_environments", "settings"]);
  assert.deepEqual(list[2].inputSchema.properties.action.enum, ["read"]);
  assert.deepEqual(help().topics, ["environments", "settings"]);
  assert.deepEqual(help("environments").topics, ["environments.ssh"]);
  assert.match(help("environments.ssh").usage, /taseo-ssh/);
  assert.equal(help("settings.configuration").error.code, "UNKNOWN_TOPIC");
  assert.equal(help("webview.cdp").error.code, "UNKNOWN_TOPIC");
  assert.equal(rpc("tools/call", { name: "settings", arguments: { action: "update" } }).isError, true);
});

test("grants and permissions control both catalog and subtopics", t => {
  const { dir, tools, help } = fixture(t, { base: "write", webview: true });
  writeFileSync(join(dir, "files"), "");
  const list = tools();
  assert.deepEqual(list.map(x => x.name), ["help", "list_environments", "emergency_files", "settings", "webview"]);
  assert.match(list[2].description, /Emergency.*SSH/);
  assert.match(help("environments.files").usage, /WRITE/);
  assert.match(help("settings.configuration").usage, /defaultIdleSeconds/);
  for (const topic of ["lifecycle", "interaction", "cdp"]) {
    assert.ok(help("webview." + topic).usage);
  }
  rmSync(join(dir, "files"));
  assert.equal(help("environments.files").error.code, "UNKNOWN_TOPIC");
});

test("disabled settings and stale sessions do not expose operations", t => {
  assert.deepEqual(fixture(t, { base: "off" }).tools().map(x => x.name), ["help", "list_environments"]);
  assert.deepEqual(fixture(t, { hostId: "old" }).tools(), []);
});
