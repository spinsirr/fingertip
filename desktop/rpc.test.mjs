import assert from "node:assert/strict";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";
import { connection } from "./plugin/transport.mjs";
import { commandFor, invoke } from "./plugin/rpc.mjs";

const manual = connection({ FINGERTIP_PHONE_IP: "100.75.0.8", FINGERTIP_TOKEN: "x".repeat(32) });
const result = { tree: "locked=yes" };
const success = { status: 200, text: JSON.stringify({ id: 1, jsonrpc: "2.0", result }) };

test("RPC sends one authenticated POST without MCP lifecycle or session headers", async () => {
  let count = 0;
  const config = { ip: manual.ip, accessToken: async () => manual.token };
  const reply = await invoke(config, "ui_tree", { bounds: true }, async (options, body) => {
    count++;
    assert.equal(options.path, "/rpc");
    assert.equal(options.method, "POST");
    assert.equal(options.headers.Authorization, "Bearer " + manual.token);
    assert.equal(options.headers["Fingertip-Retire-Token"], "1");
    assert.equal(options.headers["Content-Length"], Buffer.byteLength(body));
    assert.ok(!Object.keys(options.headers).some(h => h.toLowerCase().startsWith("mcp-")));
    assert.deepEqual(JSON.parse(body), { jsonrpc: "2.0", id: 1, method: "ui_tree", params: { bounds: true } });
    return success;
  });
  assert.equal(count, 1);
  assert.deepEqual(reply.result, result);
});

test("CLI aliases and previous call syntax map to native RPC methods", () => {
  assert.deepEqual(commandFor("tree", ["--bounds"]), { method: "ui_tree", args: { bounds: true } });
  assert.deepEqual(commandFor("tap", ["--id", "12"]), { method: "tap", args: { id: 12 } });
  assert.deepEqual(commandFor("call", ["phone_ui_tree"]), { method: "ui_tree" });
  assert.deepEqual(commandFor("call", ["future_tool"]), { method: "future_tool" });
  assert.deepEqual(commandFor("scroll", ["down"]), { method: "scroll", args: { direction: "down" } });
  assert.deepEqual(commandFor("release", []), { method: "release" });
  assert.throws(() => commandFor("tap", ["--id", "-1"]));
  assert.throws(() => commandFor("tree", ["--unknown"]));
});

test("manual token remains valid and RPC errors retain the phone reason", async () => {
  const error = { code: -32000, message: "declined", data: { code: "declined" } };
  const reply = await invoke(manual, "tap", { id: 2 }, async options => {
    assert.equal(options.headers["Fingertip-Retire-Token"], undefined);
    return { status: 200, text: JSON.stringify({ jsonrpc: "2.0", id: 1, error }) };
  });
  assert.deepEqual(reply.error, error);
});

test("no MCP fallback or action replay after error, redirect or mismatched response", async () => {
  for (const reply of [{ status: 404 }, { status: 307 }, { status: 200, text: '{"jsonrpc":"2.0","id":0,"result":{}}' }, null]) {
    let attempts = 0;
    await assert.rejects(invoke(manual, "tap", { id: 2 }, async () => {
      attempts++;
      if (!reply) throw new Error("disconnected");
      return reply;
    }));
    assert.equal(attempts, 1);
  }
});

test("CLI refuses malformed arguments without echoing input", () => {
  const cli = fileURLToPath(new URL("./plugin/cli.mjs", import.meta.url));
  for (const input of ["null", "[]", "private-invalid-text"]) {
    const run = spawnSync(process.execPath, [cli, "call", "phone_status", "-"], { input, encoding: "utf8" });
    assert.equal(run.status, 2);
    assert.equal(run.stdout, "");
    assert.ok(!run.stderr.includes(input));
  }
});
