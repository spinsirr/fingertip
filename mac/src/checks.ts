import { existsSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { z } from "zod";
import type { AgentEnv, CommandResult } from "./agents.ts";
import { PAIR_PATH } from "./mcp-http.ts";
import { APK_URL_PATH } from "./server.ts";
import { bindTailnet, readStatus, type Tailnet } from "./tailnet.ts";

export const MIN_BUN = "1.2.0";
export const DEFAULT_APK = join(import.meta.dir, "..", "..", "android", "app", "build", "outputs", "apk", "debug", "app-debug.apk");
export const APK_BUILD_COMMAND = "cd android && ./gradlew :app:assembleDebug";

// Called directly from Bun, the app binary starts the GUI instead of acting as the CLI, so the
// app's "Install CLI" wrapper comes first.
const TAILSCALE_APP = "/Applications/Tailscale.app/Contents/MacOS/tailscale";

/** True when version `a` is at least version `b`. Both are `x.y.z`. */
export function versionAtLeast(a: string, b: string): boolean {
  const pa = a.split(".").map(Number);
  const pb = b.split(".").map(Number);
  for (let i = 0; i < 3; i++) {
    const d = (pa[i] ?? 0) - (pb[i] ?? 0);
    if (d !== 0) return d > 0;
  }
  return true;
}

export function run(cmd: string[]): CommandResult {
  try {
    const r = Bun.spawnSync(cmd, { stdout: "pipe", stderr: "pipe" });
    return { ok: r.exitCode === 0, out: (r.stdout.toString() + r.stderr.toString()).trim() };
  } catch (e) {
    return { ok: false, out: e instanceof Error ? e.message : String(e) };
  }
}

/** The Tailscale CLI: TAILSCALE_BIN, then PATH, then the wrapper the macOS app installs, then the app bundle. */
export function findTailscale(): string | null {
  const fromEnv = process.env.TAILSCALE_BIN;
  if (fromEnv !== undefined) return existsSync(fromEnv) ? fromEnv : null;
  return Bun.which("tailscale") ?? ["/usr/local/bin/tailscale", TAILSCALE_APP].find((p) => existsSync(p)) ?? null;
}

export type TailscaleState = { ok: true; network: Tailnet; bin: string } | { ok: false; problem: string };

export async function tailscaleState(bin: string | null): Promise<TailscaleState> {
  if (bin === null) {
    return { ok: false, problem: `Tailscale is not installed. Install it from https://tailscale.com/download, or set TAILSCALE_BIN to the CLI path.` };
  }
  try {
    return { ok: true, network: await bindTailnet(() => readStatus(bin)), bin };
  } catch (e) {
    return { ok: false, problem: e instanceof Error ? e.message : String(e) };
  }
}

export function realAgentEnv(mcpUrl: string, scriptPath: string): AgentEnv {
  return {
    home: homedir(),
    which: (cmd) => Bun.which(cmd),
    run,
    mcpUrl,
    bridge: { command: process.execPath, args: ["run", scriptPath, "mcp"] },
  };
}

const statusSchema = z.object({
  server: z.string(),
  devices: z.array(z.object({ deviceId: z.string(), name: z.string(), model: z.string(), connected: z.boolean() })),
});
export type ServiceStatus = z.infer<typeof statusSchema>;

/** Calls the service's `phone_status` tool. Throws if the service does not answer. */
export async function fetchStatus(mcpUrl: string): Promise<ServiceStatus> {
  const client = new Client({ name: "fingertip-setup", version: "0.1.0" });
  try {
    await client.connect(new StreamableHTTPClientTransport(new URL(mcpUrl)));
    const result = await client.callTool({ name: "phone_status", arguments: {} });
    const block = (result.content as { type: string; text?: string }[]).find((c) => c.type === "text");
    if (block?.text === undefined) throw new Error("phone_status returned no text");
    return statusSchema.parse(JSON.parse(block.text));
  } finally {
    await client.close().catch(() => undefined);
  }
}

/** Asks the service for a single-use pairing payload (valid 5 minutes). */
export async function fetchPairingPayload(mcpUrl: string): Promise<string> {
  const res = await fetch(new URL(PAIR_PATH, mcpUrl), { method: "POST" });
  if (!res.ok) throw new Error(`${PAIR_PATH} answered ${res.status}: ${await res.text()}`);
  return z.object({ payload: z.string() }).parse(await res.json()).payload;
}

/** HEAD on the APK URL. Returns null when it is served, else a reason. */
export async function apkProblem(apkUrl: string): Promise<string | null> {
  try {
    const res = await fetch(apkUrl, { method: "HEAD" });
    if (res.status === 403 || res.status === 503) return "cannot verify the tailnet. Check Tailscale and restart Fingertip.";
    return res.ok ? null : `answered ${res.status} (the service has no APK; restart it with \`fingertip setup --apk <path>\`)`;
  } catch (e) {
    return `did not answer (${e instanceof Error ? e.message : e})`;
  }
}

export const apkUrlFor = (ip: string, phonePort: number): string => `http://${ip}:${phonePort}${APK_URL_PATH}`;
