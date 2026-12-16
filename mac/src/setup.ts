import { existsSync } from "node:fs";
import {
  AGENTS,
  AGENT_LABEL,
  type AgentEnv,
  type AgentName,
  detectAgents,
  isRegistered,
  register,
  snippet,
} from "./agents.ts";
import {
  APK_BUILD_COMMAND,
  MIN_BUN,
  type ServiceStatus,
  type TailscaleState,
  apkProblem,
  apkUrlFor,
  fetchPairingPayload,
  fetchStatus,
  versionAtLeast,
} from "./checks.ts";

export type SetupDeps = {
  platform: string;
  bunVersion: string;
  tailscale(): Promise<TailscaleState>;
  ports: { phone: number; mcp: number };
  /** Absolute path of the APK that the service serves. */
  apkPath: string;
  agentEnv: AgentEnv;
  /** Installs and starts the always-on service with these environment variables. */
  installService(env: Record<string, string>): void;
  serviceLoaded(): boolean;
  ask(question: string): Promise<boolean>;
  out(line: string): void;
  qr(text: string): Promise<string>;
  sleep(ms: number): Promise<void>;
  waitForServiceMs: number;
  pairTimeoutMs: number;
  pollMs: number;
};

type Step = { name: string; ok: boolean; detail: string };

const RUN_BY_HAND = (apk: string): string =>
  `On this system, run the service yourself:\n  FINGERTIP_APK=${apk} bun run src/index.ts serve`;

async function waitForService(d: SetupDeps): Promise<ServiceStatus> {
  const deadline = Date.now() + d.waitForServiceMs;
  for (;;) {
    try {
      return await fetchStatus(d.agentEnv.mcpUrl);
    } catch (e) {
      if (Date.now() >= deadline) throw e;
      await d.sleep(300);
    }
  }
}

function printSummary(d: SetupDeps, steps: Step[]): boolean {
  d.out("\nSummary");
  for (const s of steps) d.out(`  [${s.ok ? "ok" : "FAILED"}] ${s.name}: ${s.detail}`);
  return steps.every((s) => s.ok);
}

export async function runSetup(d: SetupDeps): Promise<boolean> {
  const steps: Step[] = [];
  const stop = (name: string, detail: string): false => {
    steps.push({ name, ok: false, detail });
    d.out(`\nStopped: ${detail}`);
    printSummary(d, steps);
    return false;
  };

  d.out("Step 1 of 5: check this computer");
  if (!versionAtLeast(d.bunVersion, MIN_BUN)) {
    return stop("Bun", `Bun ${d.bunVersion} is too old. Install Bun ${MIN_BUN} or newer: https://bun.sh`);
  }
  const ts = await d.tailscale();
  if (!ts.ok) return stop("Tailscale", ts.problem);
  if (!existsSync(d.apkPath)) {
    return stop("Phone app file", `no APK at ${d.apkPath}. Build it with \`${APK_BUILD_COMMAND}\`, or pass --apk <path>.`);
  }
  steps.push({ name: "Prerequisites", ok: true, detail: `Bun ${d.bunVersion}, Tailscale ${ts.network.host}, APK found` });
  if (d.platform !== "darwin") {
    d.out(RUN_BY_HAND(d.apkPath));
    return stop("Service", "automatic service install works on macOS only");
  }

  d.out("\nStep 2 of 5: install and start the service");
  try {
    // The service has no shell PATH, so it gets the full paths.
    d.installService({
      FINGERTIP_APK: d.apkPath,
      TAILSCALE_BIN: ts.bin,
      FINGERTIP_PORT: String(d.ports.phone),
      FINGERTIP_MCP_PORT: String(d.ports.mcp),
    });
  } catch (e) {
    return stop("Service", `install failed: ${e instanceof Error ? e.message : e}`);
  }
  let status: ServiceStatus;
  try {
    status = await waitForService(d);
  } catch (e) {
    return stop(
      "Service",
      `the service does not answer on ${d.agentEnv.mcpUrl} (${e instanceof Error ? e.message : e}). Read ~/.fingertip/server.log.`,
    );
  }
  steps.push({ name: "Service", ok: true, detail: `answers on ${d.agentEnv.mcpUrl}` });

  d.out("\nStep 3 of 5: put the app on the phone");
  const apkUrl = apkUrlFor(ts.network.host, d.ports.phone);
  const apkIssue = await apkProblem(apkUrl);
  if (apkIssue !== null) return stop("Phone app file", `${apkUrl} ${apkIssue}`);
  d.out("Scan this code with the phone camera, or open the link on the phone:");
  d.out(await d.qr(apkUrl));
  d.out(apkUrl);
  steps.push({ name: "Phone app file", ok: true, detail: apkUrl });

  d.out("\nStep 4 of 5: pair the phone");
  d.out(
    [
      "On the phone:",
      "  1. Install Tailscale and connect to the same tailnet as this computer. Enable MagicDNS.",
      "  2. Open the link above and install Fingertip.",
      "  3. Turn on the Fingertip Accessibility service. The app shows you how.",
      "  4. In the app, scan the code below.",
      "  5. Open App access. Allow only apps you want to share with your agent and its AI provider.",
    ].join("\n"),
  );
  if (status.devices.length > 0 && !(await d.ask(`A phone is already paired (${status.devices.map((x) => x.name).join(", ")}). Pair another one? [y/N] `))) {
    steps.push({ name: "Pairing", ok: true, detail: "already paired, skipped" });
  } else {
    steps.push(await pairPhone(d, status.devices.length));
  }

  d.out("\nStep 5 of 5: connect your agents");
  steps.push(...(await connectAgents(d)));

  return printSummary(d, steps);
}

async function pairPhone(d: SetupDeps, knownDevices: number): Promise<Step> {
  const name = "Pairing";
  const payload = await fetchPairingPayload(d.agentEnv.mcpUrl);
  d.out(await d.qr(payload));
  d.out("This code works once and expires in 5 minutes. Waiting for the phone...");
  const deadline = Date.now() + d.pairTimeoutMs;
  while (Date.now() < deadline) {
    await d.sleep(d.pollMs);
    const s = await fetchStatus(d.agentEnv.mcpUrl);
    if (s.devices.length > knownDevices) {
      const device = s.devices[s.devices.length - 1]!;
      return { name, ok: true, detail: `paired ${device.name} (${device.model})` };
    }
  }
  return { name, ok: false, detail: "the code expired before the phone paired. Run `fingertip setup` again for a new code." };
}

async function connectAgents(d: SetupDeps): Promise<Step[]> {
  const found = detectAgents(d.agentEnv);
  const steps: Step[] = [];
  for (const agent of AGENTS) {
    const label = AGENT_LABEL[agent];
    const name = `Agent ${label}`;
    if (!found.includes(agent)) {
      d.out(`\n${label} not found. To add Fingertip by hand:\n${snippet(agent, d.agentEnv)}`);
      steps.push({ name, ok: true, detail: "not installed, snippet printed" });
      continue;
    }
    try {
      if (isRegistered(agent, d.agentEnv)) {
        steps.push({ name, ok: true, detail: 'already has "fingertip", left unchanged' });
      } else if (!(await d.ask(`Add Fingertip to ${label}? [y/N] `))) {
        steps.push({ name, ok: true, detail: `skipped. By hand:\n${snippet(agent, d.agentEnv)}` });
      } else {
        register(agent, d.agentEnv);
        steps.push({ name, ok: true, detail: "registered" });
      }
    } catch (e) {
      steps.push({ name, ok: false, detail: e instanceof Error ? e.message : String(e) });
    }
  }
  return steps;
}

/** Read-only: the same checks as setup, with no changes. Returns true when all pass. */
export async function runDoctor(d: SetupDeps): Promise<boolean> {
  let allOk = true;
  const line = (ok: boolean, name: string, detail: string): void => {
    if (!ok) allOk = false;
    d.out(`[${ok ? "ok" : "FAILED"}] ${name}: ${detail}`);
  };

  line(versionAtLeast(d.bunVersion, MIN_BUN), "Bun", `${d.bunVersion} (needs ${MIN_BUN} or newer)`);
  const ts = await d.tailscale();
  line(ts.ok, "Tailscale", ts.ok ? `up, address ${ts.network.host}` : ts.problem);
  line(existsSync(d.apkPath), "Phone app file", existsSync(d.apkPath) ? d.apkPath : `missing ${d.apkPath}. Build it with \`${APK_BUILD_COMMAND}\`.`);
  if (d.platform === "darwin") {
    const loaded = d.serviceLoaded();
    line(loaded, "launchd service", loaded ? "loaded" : "not installed. Run `fingertip setup`.");
  } else {
    d.out("[--] launchd service: macOS only. Run `fingertip serve` yourself.");
  }

  let status: ServiceStatus | null = null;
  try {
    status = await fetchStatus(d.agentEnv.mcpUrl);
    line(true, "MCP port", `answers on ${d.agentEnv.mcpUrl}`);
  } catch (e) {
    line(false, "MCP port", `no answer on ${d.agentEnv.mcpUrl} (${e instanceof Error ? e.message : e})`);
  }
  if (ts.ok) {
    const issue = await apkProblem(apkUrlFor(ts.network.host, d.ports.phone));
    line(issue === null, "Phone port", issue === null ? `answers on ${ts.network.host}:${d.ports.phone}, APK is served` : issue);
  }
  if (status !== null) {
    const names = status.devices.map((x) => `${x.name}${x.connected ? " (connected)" : ""}`);
    line(names.length > 0, "Paired phones", names.length > 0 ? names.join(", ") : "none. Run `fingertip setup`.");
  }

  const found = detectAgents(d.agentEnv);
  for (const agent of AGENTS as readonly AgentName[]) {
    const label = AGENT_LABEL[agent];
    if (!found.includes(agent)) {
      d.out(`[--] ${label}: not installed`);
      continue;
    }
    try {
      const reg = isRegistered(agent, d.agentEnv);
      line(reg, label, reg ? 'has "fingertip"' : 'no "fingertip" entry. Run `fingertip setup`.');
    } catch (e) {
      line(false, label, e instanceof Error ? e.message : String(e));
    }
  }
  return allOk;
}
