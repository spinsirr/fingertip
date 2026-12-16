#!/usr/bin/env bun
import { homedir, hostname } from "node:os";
import { join, resolve } from "node:path";
import { createInterface } from "node:readline/promises";
import QRCode from "qrcode";
import { runBridge } from "./bridge.ts";
import { DEFAULT_APK, findTailscale, realAgentEnv, tailscaleState } from "./checks.ts";
import { MCP_PATH, startMcpHttp } from "./mcp-http.ts";
import { startPhoneServer } from "./server.ts";
import { installService, serviceLoaded, uninstallService } from "./service.ts";
import { type SetupDeps, runDoctor, runSetup } from "./setup.ts";
import { DeviceStore } from "./store.ts";

const PHONE_PORT = portFromEnv("FINGERTIP_PORT", 8765);
const MCP_PORT = portFromEnv("FINGERTIP_MCP_PORT", 8766);
const APK = resolve(process.env.FINGERTIP_APK ?? DEFAULT_APK);

const USAGE = `usage: fingertip <command>
  setup [--apk <path>]  guided setup: service, phone app, pairing, agents
  doctor                check the setup (read-only)
  serve                 run the always-on service (phone link + MCP over HTTP)
  mcp                   stdio MCP server that forwards to the running service
  install-service       install and start the launchd service
  uninstall-service     stop and remove the launchd service`;

function fail(message: string): never {
  console.error(`fingertip: ${message}`);
  process.exit(1);
}

function portFromEnv(name: string, fallback: number): number {
  const raw = process.env[name];
  if (raw === undefined) return fallback;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < 0 || n > 65535) fail(`${name} must be a port number, got "${raw}"`);
  return n;
}

async function serve(): Promise<void> {
  const ts = await tailscaleState(findTailscale());
  if (!ts.ok) fail(ts.problem);
  const { network } = ts;

  const store = new DeviceStore(join(homedir(), ".fingertip"));
  let phone: ReturnType<typeof startPhoneServer>;
  try {
    phone = startPhoneServer({ network, port: PHONE_PORT, serverName: hostname().split(".")[0]!.toLowerCase(), store, apkPath: APK });
  } catch (e) {
    fail(`cannot listen on ${network.host}:${PHONE_PORT}: ${e instanceof Error ? e.message : e}`);
  }
  let mcp: ReturnType<typeof startMcpHttp>;
  try {
    mcp = startMcpHttp({ port: MCP_PORT, phone, store });
  } catch (e) {
    phone.stop();
    fail(`cannot listen on 127.0.0.1:${MCP_PORT}: ${e instanceof Error ? e.message : e}`);
  }
  console.error(`[fingertip] phone link on ${phone.url}`);
  console.error(`[fingertip] MCP on ${mcp.url}`);

  const shutdown = (): void => {
    phone.stop();
    void mcp.stop().finally(() => process.exit(0));
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

async function bridge(): Promise<void> {
  const url = process.env.FINGERTIP_MCP_URL ?? `http://127.0.0.1:${MCP_PORT}${MCP_PATH}`;
  try {
    await runBridge(url);
  } catch (e) {
    fail(
      `cannot reach the service at ${url} (${e instanceof Error ? e.message : e}). Start it with \`fingertip serve\`, or install it with \`fingertip install-service\`.`,
    );
  }
}

function deps(apkPath: string): SetupDeps {
  const mcpUrl = `http://127.0.0.1:${MCP_PORT}${MCP_PATH}`;
  return {
    platform: process.platform,
    bunVersion: Bun.version,
    tailscale: () => tailscaleState(findTailscale()),
    ports: { phone: PHONE_PORT, mcp: MCP_PORT },
    apkPath,
    agentEnv: realAgentEnv(mcpUrl, import.meta.path),
    installService: (env) => installService(import.meta.path, env),
    serviceLoaded,
    async ask(question) {
      const rl = createInterface({ input: process.stdin, output: process.stdout });
      try {
        return /^y(es)?$/i.test((await rl.question(question)).trim());
      } finally {
        rl.close();
      }
    },
    out: (line) => console.log(line),
    qr: (text) => QRCode.toString(text, { type: "terminal", small: true }),
    sleep: (ms) => Bun.sleep(ms),
    waitForServiceMs: 15_000,
    pairTimeoutMs: 5 * 60_000,
    pollMs: 2_000,
  };
}

function apkFromArgs(): string {
  const i = process.argv.indexOf("--apk");
  if (i === -1) return APK;
  const value = process.argv[i + 1];
  if (value === undefined || value.startsWith("--")) fail("--apk needs a path");
  return resolve(value);
}

const command = process.argv[2];
switch (command) {
  case "setup":
    process.exit((await runSetup(deps(apkFromArgs()))) ? 0 : 1);
    break;
  case "doctor":
    process.exit((await runDoctor(deps(APK))) ? 0 : 1);
    break;
  case "serve":
    await serve();
    break;
  case "mcp":
    await bridge();
    break;
  case "install-service":
    installService(import.meta.path);
    break;
  case "uninstall-service":
    uninstallService();
    break;
  default:
    fail(command === undefined ? USAGE : `unknown command "${command}"\n${USAGE}`);
}
