import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { startMcpHttp } from "../src/mcp-http.ts";
import { startPhoneServer } from "../src/server.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "../test/loopback.ts";

// Fail if port 8766 is in use. Never test against a running user's service.
const dir = mkdtempSync(join(tmpdir(), "Fingertip plugin "));
const root = join(dir, "install");
const store = new DeviceStore(join(dir, "data"));
const phone = startPhoneServer({ network, port: 0, serverName: "test-mac", store });
const client = new Client({ name: "plugin-test", version: "1" });
let mcp: ReturnType<typeof startMcpHttp> | undefined;
try {
  mcp = startMcpHttp({ port: 8766, phone, store });
  const archive = resolve(import.meta.dir, "../dist/fingertip.zip");
  const unzip = Bun.spawnSync(["unzip", "-q", archive, "-d", root]);
  assert.ok(unzip.success, unzip.stderr.toString());
  const manifest = await Bun.file(join(root, "plugin.json")).json();
  const settings = manifest.extensions["com.openai"];
  for (const file of [settings.onboardingSkill, settings.interface.logo, settings.interface.composerIcon]) {
    assert.ok(await Bun.file(join(root, file)).exists(), file);
  }
  const config = await Bun.file(join(root, "mcp.json")).json();
  const entry = config.mcpServers.fingertip;
  const expand = (s: string) => s.replace("${PLUGIN_ROOT}", root);
  assert.equal(entry.type, "stdio");
  await client.connect(new StdioClientTransport({
    command: entry.command, args: entry.args.map(expand), cwd: expand(entry.cwd),
    env: { HOME: dir, FINGERTIP_MCP_URL: "http://127.0.0.1:1/ignored" },
  }));
  const { tools } = await client.listTools();
  const names = tools.map(t => t.name);
  assert.equal(names.length, 10);
  for (const test of settings.review.test_cases.positive) {
    for (const name of test.tools_triggered.split(", ")) assert.ok(names.includes(name), name);
  }
  for (const name of ["phone_pair", "phone_unpair", "unknown"]) {
    assert.ok(!names.includes(name));
    const denied = await client.callTool({ name, arguments: {} });
    assert.equal(denied.isError, true);
    assert.deepEqual(denied.content, [{ type: "text", text: "Tool unavailable in the desktop plugin." }]);
  }
  const status = await client.callTool({ name: "phone_status" });
  assert.deepEqual(status.content, [{ type: "text", text: JSON.stringify({ server: phone.url, devices: [] }) }]);
  const screen = await client.callTool({ name: "phone_ui_tree" });
  assert.equal(screen.isError, true);
  assert.match(JSON.stringify(screen.content), /no_phone/);
  console.log("ZIP passed discovery, tool restrictions, status and disconnected-phone checks.");
} finally {
  await client.close();
  await mcp?.stop();
  phone.stop();
  rmSync(dir, { recursive: true, force: true });
}
