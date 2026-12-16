import { afterAll, beforeAll, expect, test } from "bun:test";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { startMcpHttp } from "../src/mcp-http.ts";
import { startPhoneServer } from "../src/server.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "./loopback.ts";

const dir = mkdtempSync(join(tmpdir(), "fingertip-mcp-test-"));
const store = new DeviceStore(dir);
const phone = startPhoneServer({ network, port: 0, serverName: "test-mac", store });
const mcp = startMcpHttp({ port: 0, phone, store });
afterAll(async () => {
  phone.stop();
  await mcp.stop();
  rmSync(dir, { recursive: true });
});

const TREE = 'screen: package=com.example size=1080x2400 rotation=0 locked=no\n[0] Button "OK" (click)';
type Cmd = { name: string; args: Record<string, unknown> };
const sent: Cmd[] = [];
const clients: unknown[] = [];
const controllers: unknown[] = [];

/** A fake phone that pairs and answers like the app: a tree for ui_tree and actions, { ok: name } otherwise. */
async function connectFakePhone(): Promise<void> {
  const token = (JSON.parse(await phone.newPairingPayload()) as { token: string }).token;
  const ws = new WebSocket(phone.url);
  ws.onmessage = (e) => {
    const m = JSON.parse(String(e.data)) as Record<string, unknown> & Cmd;
    if (m.type === "challenge") {
      ws.send(JSON.stringify({ type: "pair", token, deviceName: "T", model: "m", androidSdk: 36 }));
    } else if (m.type === "cmd") {
      sent.push({ name: m.name, args: m.args });
      clients.push(m.client);
      controllers.push(m.controller);
      if (m.name === "launch" && m.args.package === "locked.app") {
        ws.send(JSON.stringify({ type: "result", id: m.id, ok: false, code: "locked", error: "The phone is locked." }));
        return;
      }
      const data =
        m.name === "ui_tree"
          ? { tree: TREE }
          : m.name === "scroll"
            ? m.args.untilText
              ? { settled: true, tree: TREE, target: "RecyclerView (scroll)", outcome: "found", scrolls: 3, swiped: false, found: '[0] Button "OK" (click)' }
              : { settled: true, tree: TREE, target: "RecyclerView (scroll)", outcome: "end", scrolls: 0, swiped: false }
          : m.name === "screenshot"
            ? { jpeg: "AAAA", width: 540, height: 1200, scale: 0.5, ...(m.args.marks ? { tree: TREE } : {}) }
          : ["tap", "swipe", "type", "key", "launch"].includes(m.name)
            ? { settled: m.name !== "swipe", tree: TREE, ...(m.args.text ? { target: `Button "${m.args.text}"` } : {}) }
            : { ok: m.name };
      ws.send(JSON.stringify({ type: "result", id: m.id, ok: true, data }));
    }
  };
  while (phone.connectedDeviceIds().length === 0) await Bun.sleep(10);
}

beforeAll(connectFakePhone);

async function client(name = "test"): Promise<Client> {
  const c = new Client({ name, version: "0" });
  await c.connect(new StreamableHTTPClientTransport(new URL(mcp.url)));
  return c;
}

test("two clients at once list tools and reach the phone", async () => {
  const [a, b] = await Promise.all([client(), client()]);
  for (const c of [a, b]) {
    const { tools } = await c.listTools();
    expect(tools.length).toBe(12);
    expect(tools.find(t => t.name === "phone_tap")?.annotations?.destructiveHint).toBe(true);
    expect(tools.find(t => t.name === "phone_ui_tree")?.annotations?.readOnlyHint).toBe(true);
  }
  const [ra, rb] = await Promise.all([
    a.callTool({ name: "phone_list_apps" }),
    b.callTool({ name: "phone_ui_tree" }),
  ]);
  expect(ra.content).toEqual([{ type: "text", text: JSON.stringify({ ok: "list_apps" }) }]);
  expect(rb.content).toEqual([{ type: "text", text: TREE }]);
  await a.close();
  // Closing one client leaves the other usable.
  expect((await b.listTools()).tools.length).toBe(12);
  await b.close();
});

test("same-name HTTP and stdio clients keep distinct controllers across calls", async () => {
  const agent = { name: "same-agent", version: "0" };
  const http = new Client(agent);
  const stdio = new Client(agent);
  const httpTransport = new StreamableHTTPClientTransport(new URL(mcp.url));
  const stdioTransport = new StdioClientTransport({
    command: process.execPath,
    args: ["run", join(import.meta.dir, "../src/index.ts"), "mcp"],
    env: { FINGERTIP_MCP_URL: mcp.url },
  });

  try {
    await Promise.all([http.connect(httpTransport), stdio.connect(stdioTransport)]);
    const start = controllers.length;
    for (const c of [http, stdio, http, stdio]) {
      const result = await c.callTool({ name: "phone_ui_tree" });
      expect(result.content).toEqual([{ type: "text", text: TREE }]);
    }
    expect(clients.slice(start)).toEqual(Array(4).fill(agent.name));
    const [first, second] = controllers.slice(start);
    expect(first).toEqual(expect.any(String));
    expect(second).toEqual(expect.any(String));
    expect(first).not.toBe("");
    expect(second).not.toBe("");
    expect(first).not.toBe(second);
    expect(first).not.toBe(agent.name);
    expect(second).not.toBe(agent.name);
    expect(first).not.toBe(httpTransport.sessionId);
    expect(controllers.slice(start)).toEqual([first, second, first, second]);
  } finally {
    await Promise.all([http.close(), stdio.close()]);
  }
});

test("actions return the new screen; phone_tap takes exactly one target", async () => {
  const c = await client();
  const call = async (name: string, args: Record<string, unknown>) => {
    const r = (await c.callTool({ name, arguments: args })) as { isError?: boolean; content: { text: string }[] };
    return { isError: r.isError ?? false, text: r.content[0]!.text };
  };

  sent.length = 0;
  expect(await call("phone_tap", { text: "OK", long: true })).toEqual({
    isError: false,
    text: `Long-pressed Button "OK". The screen settled.\n${TREE}`,
  });
  expect((await call("phone_tap", { x: 5, y: 6 })).text).toStartWith("Tapped (5, 6). The screen settled.\n");
  expect((await call("phone_swipe", { x1: 0, y1: 900, x2: 0, y2: 100 })).text).toContain("still changing after 3 s");
  expect((await call("phone_ui_tree", { bounds: true })).text).toBe(TREE);
  expect(sent).toEqual([
    { name: "tap", args: { text: "OK", long: true } },
    { name: "tap", args: { x: 5, y: 6 } },
    { name: "swipe", args: { x1: 0, y1: 900, x2: 0, y2: 100, ms: 300 } },
    { name: "ui_tree", args: { bounds: true } },
  ]);

  for (const bad of [{ id: 1, text: "OK" }, { x: 5 }, {}]) {
    expect(await call("phone_tap", bad)).toEqual({
      isError: true,
      text: "bad_args: Give exactly one target: id, text, or both x and y. Fix the arguments as the tool description says.",
    });
  }
  expect(sent.length).toBe(4);

  expect((await call("phone_scroll", { direction: "down", untilText: "OK" })).text).toBe(
    `Scrolled RecyclerView (scroll) down 3 times; found [0] Button "OK" (click). The screen settled.\n${TREE}`,
  );
  expect((await call("phone_scroll", { direction: "up", id: 2 })).text).toStartWith(
    "RecyclerView (scroll) cannot scroll up: it is at the end. The screen settled.\n",
  );
  expect(sent.slice(4)).toEqual([
    { name: "scroll", args: { direction: "down", untilText: "OK" } },
    { name: "scroll", args: { direction: "up", id: 2 } },
  ]);

  expect(await call("phone_launch", { package: "locked.app" })).toEqual({
    isError: true,
    text: "locked: The phone is locked. Ask the user to unlock it, then retry.",
  });
  await c.close();
});

test("phone_screenshot marks node ids by default and returns the tree", async () => {
  const c = await client();
  const shot = async (args: Record<string, unknown>) =>
    (await c.callTool({ name: "phone_screenshot", arguments: args })).content as { type: string; text?: string }[];
  sent.length = 0;
  const marked = await shot({});
  expect(marked[0]!.type).toBe("image");
  expect(marked[1]!.text).toStartWith("Each box is a node; its label is the node id in this tree. width=540");
  expect(marked[1]!.text).toEndWith(`\n${TREE}`);
  const plain = await shot({ marks: false, maxSide: 800 });
  expect(plain[1]!.text).toStartWith("width=540 height=1200 scale=0.5");
  expect(sent).toEqual([
    { name: "screenshot", args: { marks: true } },
    { name: "screenshot", args: { marks: false, maxSide: 800 } },
  ]);
  await c.close();
});

test("each command names the MCP client that sent it", async () => {
  const [claude, codex] = await Promise.all([client("claude-code"), client("codex-mcp-client")]);
  clients.length = 0;
  await claude.callTool({ name: "phone_ui_tree" });
  await codex.callTool({ name: "phone_key", arguments: { key: "back" } });
  expect(clients).toEqual(["claude-code", "codex-mcp-client"]);
  await Promise.all([claude.close(), codex.close()]);
});

test("a foreign Origin is refused, a local one is not", async () => {
  const init = {
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "0" } },
  };
  const post = (origin: string) =>
    fetch(mcp.url, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        accept: "application/json, text/event-stream",
        origin,
      },
      body: JSON.stringify(init),
    });
  expect((await post("https://evil.example")).status).toBe(403);
  expect((await post("http://localhost.evil.example:8766")).status).toBe(403);
  const ok = await post("http://localhost:3000");
  expect(ok.status).toBe(200);
  await ok.body?.cancel();
});
