import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";

export const SERVER_NAME = "fingertip";

export type AgentName = "claude" | "codex" | "cursor";
export const AGENTS: readonly AgentName[] = ["claude", "codex", "cursor"];

export const AGENT_LABEL: Record<AgentName, string> = {
  claude: "Claude Code",
  codex: "Codex",
  cursor: "Cursor",
};

export type CommandResult = { ok: boolean; out: string };

export type AgentEnv = {
  home: string;
  /** Path of an executable on PATH, or null. */
  which(cmd: string): string | null;
  run(cmd: string[]): CommandResult;
  /** The HTTP MCP endpoint of the service. */
  mcpUrl: string;
  /** Stdio bridge command, for tools that cannot use the HTTP endpoint. */
  bridge: { command: string; args: string[] };
};

export const codexConfigPath = (home: string): string => join(home, ".codex", "config.toml");
export const cursorConfigPath = (home: string): string => join(home, ".cursor", "mcp.json");

export function detectAgents(env: AgentEnv): AgentName[] {
  const found: AgentName[] = [];
  if (env.which("claude") !== null) found.push("claude");
  if (env.which("codex") !== null || existsSync(codexConfigPath(env.home))) found.push("codex");
  if (existsSync(cursorConfigPath(env.home))) found.push("cursor");
  return found;
}

function readCursor(path: string): { mcpServers?: Record<string, unknown>; [k: string]: unknown } {
  if (!existsSync(path)) return {};
  try {
    const parsed: unknown = JSON.parse(readFileSync(path, "utf8"));
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) throw new Error("not a JSON object");
    return parsed as Record<string, unknown>;
  } catch (e) {
    throw new Error(`cannot read ${path} (${e instanceof Error ? e.message : e}). Fix the file, or add the entry by hand.`);
  }
}

const CODEX_TABLE = new RegExp(`^\\s*\\[\\s*mcp_servers\\s*\\.\\s*"?${SERVER_NAME}"?\\s*\\]`, "m");

export function isRegistered(agent: AgentName, env: AgentEnv): boolean {
  switch (agent) {
    case "claude":
      return env.run(["claude", "mcp", "get", SERVER_NAME]).ok;
    case "codex": {
      const path = codexConfigPath(env.home);
      return existsSync(path) && CODEX_TABLE.test(readFileSync(path, "utf8"));
    }
    case "cursor": {
      const servers = readCursor(cursorConfigPath(env.home)).mcpServers;
      return servers !== undefined && SERVER_NAME in servers;
    }
  }
}

function atomicWrite(path: string, text: string): void {
  mkdirSync(dirname(path), { recursive: true });
  const tmp = `${path}.fingertip.tmp`;
  writeFileSync(tmp, text);
  renameSync(tmp, path);
}

/** Adds the server. Throws if the server already exists, or if the tool refuses. Other entries stay as they are. */
export function register(agent: AgentName, env: AgentEnv): void {
  if (isRegistered(agent, env)) throw new Error(`${AGENT_LABEL[agent]} already has "${SERVER_NAME}"`);
  switch (agent) {
    case "claude": {
      const r = env.run(["claude", "mcp", "add", "--transport", "http", "-s", "user", SERVER_NAME, env.mcpUrl]);
      if (!r.ok) throw new Error(`\`claude mcp add\` failed: ${r.out}`);
      return;
    }
    case "codex": {
      const path = codexConfigPath(env.home);
      const old = existsSync(path) ? readFileSync(path, "utf8") : "";
      const sep = old === "" || old.endsWith("\n\n") ? "" : old.endsWith("\n") ? "\n" : "\n\n";
      atomicWrite(path, `${old}${sep}${codexSnippet(env)}\n`);
      return;
    }
    case "cursor": {
      const path = cursorConfigPath(env.home);
      const config = readCursor(path);
      config.mcpServers = { ...config.mcpServers, [SERVER_NAME]: cursorEntry(env) };
      atomicWrite(path, `${JSON.stringify(config, null, 2)}\n`);
      return;
    }
  }
}

const cursorEntry = (env: AgentEnv) => ({ command: env.bridge.command, args: env.bridge.args });

function codexSnippet(env: AgentEnv): string {
  return `[mcp_servers.${SERVER_NAME}]\nurl = "${env.mcpUrl}"`;
}

/** What a user pastes by hand when the tool is not installed. */
export function snippet(agent: AgentName, env: AgentEnv): string {
  switch (agent) {
    case "claude":
      return `claude mcp add --transport http -s user ${SERVER_NAME} ${env.mcpUrl}`;
    case "codex":
      return `# add to ${codexConfigPath("~")}\n${codexSnippet(env)}`;
    case "cursor":
      return `// add to ${cursorConfigPath("~")}\n${JSON.stringify({ mcpServers: { [SERVER_NAME]: cursorEntry(env) } }, null, 2)}`;
  }
}
