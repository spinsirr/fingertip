import { afterEach, beforeEach, expect, test } from "bun:test";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { type AgentEnv, cursorConfigPath } from "../src/agents.ts";
import { startMcpHttp } from "../src/mcp-http.ts";
import { startPhoneServer } from "../src/server.ts";
import { type SetupDeps, runDoctor, runSetup } from "../src/setup.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "./loopback.ts";
import { plist } from "../src/service.ts";

let dir: string;
let home: string;
let apk: string;
let store: DeviceStore;
let phone: ReturnType<typeof startPhoneServer> | null;
let mcp: ReturnType<typeof startMcpHttp> | null;
let lines: string[];
let installed: Record<string, string> | null;
let answers: boolean[];

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), "fingertip-setup-test-"));
  home = join(dir, "home");
  mkdirSync(join(home, ".cursor"), { recursive: true });
  writeFileSync(cursorConfigPath(home), "{}");
  apk = join(dir, "app.apk");
  writeFileSync(apk, "apk");
  store = new DeviceStore(join(dir, "state"));
  phone = null;
  mcp = null;
  lines = [];
  installed = null;
  answers = [true];
});
afterEach(async () => {
  phone?.stop();
  await mcp?.stop();
  rmSync(dir, { recursive: true, force: true });
});

function deps(over: Partial<SetupDeps> = {}): SetupDeps {
  const agentEnv: AgentEnv = {
    home,
    which: () => null,
    run: () => ({ ok: false, out: "" }),
    mcpUrl: "",
    bridge: { command: "/bin/bun", args: ["run", "/x/index.ts", "mcp"] },
  };
  const d: SetupDeps = {
    platform: "darwin",
    bunVersion: "1.4.2",
    tailscale: async () => ({ ok: true, network, bin: "/ts" }),
    ports: { phone: 0, mcp: 0 },
    apkPath: apk,
    agentEnv,
    // Stands in for launchd: starts the servers on spare ports and records the env.
    installService(env) {
      installed = env;
      phone = startPhoneServer({ network, port: 0, serverName: "t", store, apkPath: env.FINGERTIP_APK });
      mcp = startMcpHttp({ port: 0, phone, store });
      d.ports.phone = phone.port;
      d.agentEnv.mcpUrl = mcp.url;
    },
    serviceLoaded: () => installed !== null,
    ask: async () => answers.shift() ?? false,
    out: (l) => lines.push(l),
    qr: async (t) => `QR(${t.length})`,
    sleep: (ms) => Bun.sleep(Math.min(ms, 20)),
    waitForServiceMs: 2000,
    pairTimeoutMs: 3000,
    pollMs: 20,
    ...over,
  };
  return d;
}

/** Plays the phone: pairs with the single-use token as soon as the QR payload is printed. */
function pairWhenAsked(d: SetupDeps): void {
  const orig = d.qr;
  d.qr = async (text) => {
    if (text.startsWith("{")) {
      const { token, url } = JSON.parse(text) as { token: string; url: string };
      const ws = new WebSocket(url);
      ws.onmessage = (e) => {
        if (JSON.parse(String(e.data)).type === "challenge") {
          ws.send(JSON.stringify({ type: "pair", token, deviceName: "Pixel", model: "m", androidSdk: 36 }));
        }
      };
    }
    return orig(text);
  };
}

test("setup: installs, serves the APK, pairs, registers Cursor", async () => {
  const d = deps();
  pairWhenAsked(d);
  expect(await runSetup(d)).toBe(true);
  expect(installed?.FINGERTIP_APK).toBe(apk);
  expect(installed?.TAILSCALE_BIN).toBe("/ts");
  const out = lines.join("\n");
  expect(out).toContain(`/fingertip.apk`);
  expect(out).toContain("paired Pixel");
  expect(out).toContain("[ok] Agent Cursor: registered");
  expect(out).toContain("Claude Code not found");
  expect(store.list()).toHaveLength(1);
});

test("setup: a pairing code that nobody scans fails the run", async () => {
  expect(await runSetup(deps({ pairTimeoutMs: 100 }))).toBe(false);
  expect(lines.join("\n")).toContain("the code expired");
});

test("setup: a missing APK stops before the service is installed", async () => {
  expect(await runSetup(deps({ apkPath: join(dir, "none.apk") }))).toBe(false);
  expect(installed).toBeNull();
  expect(lines.join("\n")).toContain("assembleDebug");
});

test("setup: missing Tailscale and an old Bun are named", async () => {
  expect(await runSetup(deps({ tailscale: async () => ({ ok: false, problem: "Tailscale is not installed." }) }))).toBe(false);
  expect(lines.join("\n")).toContain("Tailscale is not installed.");
  lines = [];
  expect(await runSetup(deps({ bunVersion: "0.9.0" }))).toBe(false);
  expect(lines.join("\n")).toContain("too old");
  expect(installed).toBeNull();
});

test("setup: other systems get the manual command", async () => {
  expect(await runSetup(deps({ platform: "linux" }))).toBe(false);
  expect(lines.join("\n")).toContain("serve");
  expect(installed).toBeNull();
});

test("doctor: reports a down service and does not install", async () => {
  const d = deps();
  d.agentEnv.mcpUrl = "http://127.0.0.1:1/mcp";
  expect(await runDoctor(d)).toBe(false);
  expect(lines.join("\n")).toContain("[FAILED] MCP port");
  expect(installed).toBeNull();
});

test("doctor: a healthy service with a paired phone passes", async () => {
  const d = deps();
  pairWhenAsked(d);
  await runSetup(d);
  lines = [];
  d.ports.phone = phone!.port;
  expect(await runDoctor(d)).toBe(true);
  expect(lines.join("\n")).toContain("Paired phones: Pixel");
  expect(lines.join("\n")).toContain('Cursor: has "fingertip"');
});

test("plist carries the environment", () => {
  const text = plist("/bun", "/s.ts", { FINGERTIP_APK: "/a & b.apk" });
  expect(text).toContain("<key>EnvironmentVariables</key>");
  expect(text).toContain("<string>/a &amp; b.apk</string>");
  expect(plist("/bun", "/s.ts")).not.toContain("EnvironmentVariables");
});
