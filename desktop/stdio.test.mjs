import assert from "node:assert/strict";
import { Readable } from "node:stream";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";
import { connection, invoke, relay } from "./plugin/stdio.mjs";

const env = { FINGERTIP_PHONE_IP: "100.75.0.8", FINGERTIP_TOKEN: "x".repeat(32) };

test("refuses non-tailnet hosts and invalid tokens before sending", () => {
  for (const host of ["localhost", "127.0.0.1", "100.128.0.1", "100.75.0.8:1234", "100.75.0.8@example.com"]) {
    assert.throws(() => connection({ ...env, FINGERTIP_PHONE_IP: host }));
  }
  assert.throws(() => connection({ ...env, FINGERTIP_TOKEN: "" }));
});

test("forwards Android's schemas, notifications and errors without reimplementing tools", async () => {
  const messages = [
    { jsonrpc: "2.0", id: 1, method: "initialize" },
    { jsonrpc: "2.0", method: "notifications/initialized" },
    { jsonrpc: "2.0", id: 2, method: "tools/list" },
    { jsonrpc: "2.0", id: 3, method: "tools/call", params: { name: "future_tool", arguments: { label: "示例" } } },
  ];
  const replies = [
    { jsonrpc: "2.0", id: 1, result: { protocolVersion: "2025-06-18" } },
    null,
    { jsonrpc: "2.0", id: 2, result: { tools: [{ name: "future_tool", inputSchema: { type: "object" } }] } },
    { jsonrpc: "2.0", id: 3, result: { isError: true, content: [{ type: "text", text: "declined" }] } },
  ];
  const sent = [], output = [];
  const input = Readable.from(messages.map(m => JSON.stringify(m) + "\n"));
  await relay(connection(env), input, { write: line => output.push(JSON.parse(line)) }, async (options, body) => {
    const i = sent.length;
    sent.push({ options, body });
    return { status: i === 1 ? 202 : 200, session: i === 0 ? "first" : undefined, text: JSON.stringify(replies[i]) };
  });
  assert.deepEqual(output, replies.filter(Boolean));
  assert.equal(sent.length, 5);
  for (const [i, { options, body }] of sent.entries()) {
    assert.equal(options.hostname, env.FINGERTIP_PHONE_IP);
    assert.equal(options.headers.Authorization, "Bearer " + env.FINGERTIP_TOKEN);
    assert.equal(options.headers["Content-Length"], Buffer.byteLength(body));
    if (i > 0) assert.equal(options.headers["Mcp-Session-Id"], "first");
    if (i < 4) assert.deepEqual(JSON.parse(body), messages[i]);
    else assert.equal(options.method, "DELETE");
  }
});

test("stops on redirects without replaying the request", async () => {
  let count = 0;
  await assert.rejects(relay(connection(env), Readable.from(["{}\n"]), process.stdout, async () => {
    count++;
    return { status: 307 };
  }));
  assert.equal(count, 1);
});

test("CLI discovers tools and calls through fresh MCP sessions", async () => {
  const config = { ip: env.FINGERTIP_PHONE_IP, accessToken: async () => env.FINGERTIP_TOKEN };
  const calls = [];
  let ended = 0;
  async function transport(options, body) {
    if (options.method === "DELETE") {
      assert.equal(options.headers["Fingertip-Retire-Token"], "1");
      assert.equal(options.headers["Mcp-Session-Id"], "cli");
      ended++;
      return { status: 204 };
    }
    const { id, method, params } = JSON.parse(body);
    const respond = result => ({ status: 200, text: JSON.stringify({ id, result }) });
    if (method === "initialize") {
      return { ...respond({ protocolVersion: params.protocolVersion, capabilities: { tools: {} } }), session: "cli" };
    }
    assert.equal(options.headers["Mcp-Session-Id"], "cli");
    if (method === "notifications/initialized") {
      assert.equal(id, undefined);
      return { status: 202 };
    }
    if (method === "tools/list") return respond({ tools: [{ name: "future_tool" }] });
    assert.equal(method, "tools/call");
    calls.push(params);
    if (calls.length > 1) throw new Error("disconnected");
    return respond({ isError: true, content: [{ type: "text", text: "declined" }] });
  }
  assert.equal((await invoke(config, undefined, {}, transport)).result.tools[0].name, "future_tool");
  assert.ok((await invoke(config, "future_tool", { test: true }, transport)).result.isError);
  assert.deepEqual(calls, [{ name: "future_tool", arguments: { test: true } }]);
  await assert.rejects(invoke(config, "future_tool", {}, transport), /disconnected/);
  assert.equal(calls.length, 2);
  assert.equal(ended, 3);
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
