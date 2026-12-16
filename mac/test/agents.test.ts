import { afterEach, beforeEach, expect, test } from "bun:test";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  type AgentEnv,
  codexConfigPath,
  cursorConfigPath,
  detectAgents,
  isRegistered,
  register,
  snippet,
} from "../src/agents.ts";

let home: string;
let ran: string[][];
let onPath: string[];
let claudeHas: boolean;

const env = (): AgentEnv => ({
  home,
  which: (cmd) => (onPath.includes(cmd) ? `/bin/${cmd}` : null),
  run: (cmd) => {
    ran.push(cmd);
    if (cmd[2] === "get") return { ok: claudeHas, out: "" };
    return { ok: true, out: "" };
  },
  mcpUrl: "http://127.0.0.1:9/mcp",
  bridge: { command: "/bin/bun", args: ["run", "/x/index.ts", "mcp"] },
});

beforeEach(() => {
  home = mkdtempSync(join(tmpdir(), "fingertip-agents-"));
  ran = [];
  onPath = [];
  claudeHas = false;
});
afterEach(() => rmSync(home, { recursive: true, force: true }));

test("detects agents from PATH and config files", () => {
  expect(detectAgents(env())).toEqual([]);
  onPath = ["claude"];
  mkdirSync(join(home, ".cursor"));
  writeFileSync(cursorConfigPath(home), "{}");
  mkdirSync(join(home, ".codex"));
  writeFileSync(codexConfigPath(home), "");
  expect(detectAgents(env())).toEqual(["claude", "codex", "cursor"]);
});

test("claude: runs the documented add command, skips when it exists", () => {
  register("claude", env());
  expect(ran.at(-1)).toEqual(["claude", "mcp", "add", "--transport", "http", "-s", "user", "fingertip", "http://127.0.0.1:9/mcp"]);
  claudeHas = true;
  ran = [];
  expect(isRegistered("claude", env())).toBe(true);
  expect(() => register("claude", env())).toThrow("already has");
  expect(ran.some((c) => c[2] === "add")).toBe(false);
});

test("codex: appends a table and keeps existing content", () => {
  mkdirSync(join(home, ".codex"));
  const old = 'model = "x"\n\n[mcp_servers.other]\nurl = "http://o/mcp"\n';
  writeFileSync(codexConfigPath(home), old);
  expect(isRegistered("codex", env())).toBe(false);
  register("codex", env());
  const text = readFileSync(codexConfigPath(home), "utf8");
  expect(text.startsWith(old)).toBe(true);
  expect(text).toContain('[mcp_servers.fingertip]\nurl = "http://127.0.0.1:9/mcp"');
  expect(isRegistered("codex", env())).toBe(true);
  expect(() => register("codex", env())).toThrow("already has");
});

test("codex: creates the file when it is missing", () => {
  register("codex", env());
  expect(existsSync(codexConfigPath(home))).toBe(true);
  expect(isRegistered("codex", env())).toBe(true);
});

test("cursor: adds the stdio bridge and keeps other servers", () => {
  mkdirSync(join(home, ".cursor"));
  writeFileSync(cursorConfigPath(home), JSON.stringify({ mcpServers: { other: { url: "http://o" } }, extra: 1 }));
  register("cursor", env());
  const json = JSON.parse(readFileSync(cursorConfigPath(home), "utf8"));
  expect(json.extra).toBe(1);
  expect(json.mcpServers.other).toEqual({ url: "http://o" });
  expect(json.mcpServers.fingertip).toEqual({ command: "/bin/bun", args: ["run", "/x/index.ts", "mcp"] });
  expect(() => register("cursor", env())).toThrow("already has");
});

test("cursor: a broken config file is an error, not overwritten", () => {
  mkdirSync(join(home, ".cursor"));
  writeFileSync(cursorConfigPath(home), "{ not json");
  expect(() => register("cursor", env())).toThrow("cannot read");
  expect(readFileSync(cursorConfigPath(home), "utf8")).toBe("{ not json");
});

test("snippets name the endpoint", () => {
  expect(snippet("claude", env())).toContain("http://127.0.0.1:9/mcp");
  expect(snippet("codex", env())).toContain("[mcp_servers.fingertip]");
  expect(snippet("cursor", env())).toContain('"fingertip"');
});
