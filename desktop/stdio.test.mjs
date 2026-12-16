import assert from "node:assert/strict";
import { Readable } from "node:stream";
import { test } from "node:test";
import { connection } from "./plugin/transport.mjs";
import { relay } from "./plugin/stdio.mjs";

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
    assert.equal(options.path, "/mcp");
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
