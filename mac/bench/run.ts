// Runs fixed phone tasks with a headless Claude agent that has only the Fingertip tools,
// then checks each answer against the phone through read-only adb commands.
// Usage: bun bench/run.ts <label> [model:effort ...]   (default: claude-haiku-5-5:low claude-sonnet-5-5:medium)
import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ADB = process.env.ADB ?? "/opt/homebrew/share/android-commandlinetools/platform-tools/adb";
const MCP_URL = process.env.FINGERTIP_MCP_URL ?? "http://127.0.0.1:8766/mcp";

function adb(...args: string[]): string {
  const r = Bun.spawnSync([ADB, "shell", ...args]);
  if (r.exitCode !== 0) throw new Error(`adb ${args.join(" ")} failed: ${r.stderr.toString()}`);
  return r.stdout.toString().trim();
}

const foreground = () => adb("dumpsys", "activity", "activities").match(/topResumedActivity=\S+ \S+ (\S+)\//)?.[1] ?? "";

type Task = { id: string; prompt: string; reset: string[]; check: (answer: string) => boolean };

const tasks: Task[] = [
  {
    id: "android_version",
    prompt: "Open the Settings app on the phone and find the Android version. Answer with only the version number.",
    reset: ["com.android.settings"],
    check: (a) => a.includes(adb("getprop", "ro.build.version.release")),
  },
  {
    id: "battery",
    prompt: "Open the Settings app on the phone and find the battery percentage there. Answer with only the number.",
    reset: ["com.android.settings"],
    check: (a) => {
      const level = Number(adb("dumpsys", "battery").match(/level: (\d+)/)?.[1]);
      const said = Number(a.match(/\d+/)?.[0]);
      return Math.abs(level - said) <= 3;
    },
  },
  {
    id: "fingertip_title",
    prompt: "Open the Fingertip app on the phone and tell me the large title on its main screen. Answer with only the title.",
    reset: [],
    check: (a) => /connected/i.test(a),
  },
  {
    id: "wifi_name",
    prompt: "In the phone's Settings app, use the search in Settings to open the Wi-Fi page. Answer with only the name of the connected Wi-Fi network.",
    reset: ["com.android.settings"],
    check: (a) => {
      const ssid = adb("dumpsys", "wifi").match(/mWifiInfo SSID: "([^"]+)"/)?.[1];
      return ssid !== undefined && a.includes(ssid);
    },
  },
  {
    id: "browser_search",
    prompt: "Open the Edge browser on the phone, search the web for: tailscale android. Answer with only the title of the first search result.",
    reset: ["com.microsoft.emmx"],
    check: (a) => foreground() === "com.microsoft.emmx" && /tailscale/i.test(a),
  },
];

type Run = {
  label: string; model: string; effort: string; task: string; pass: boolean; answer: string;
  toolCalls: number; byTool: Record<string, number>; turns: number; inputTokens: number;
  outputTokens: number; costUsd: number; seconds: number; error?: string;
};

async function runOne(label: string, model: string, effort: string, task: Task, cwd: string, mcpConfig: string, transcripts: string): Promise<Run> {
  adb("input", "keyevent", "KEYCODE_WAKEUP");
  for (const pkg of task.reset) adb("am", "force-stop", pkg);
  adb("input", "keyevent", "KEYCODE_HOME");
  await Bun.sleep(1500);

  const started = Date.now();
  const proc = Bun.spawn(
    [
      "claude", "-p", task.prompt,
      "--model", model, "--effort", effort,
      "--output-format", "stream-json", "--verbose",
      "--strict-mcp-config", "--mcp-config", mcpConfig,
      "--allowedTools", "mcp__fingertip__*",
      "--no-session-persistence",
    ],
    { cwd, stdout: "pipe", stderr: "pipe" },
  );
  const timeout = setTimeout(() => proc.kill(), 6 * 60_000);
  const out = await new Response(proc.stdout).text();
  await proc.exited;
  clearTimeout(timeout);
  // Kept so a later read can say why the agent took each screenshot or extra call.
  writeFileSync(join(transcripts, `${model}-${effort}-${task.id}.jsonl`), out);

  const byTool: Record<string, number> = {};
  let result: { result?: string; num_turns?: number; total_cost_usd?: number; is_error?: boolean;
    usage?: { input_tokens?: number; output_tokens?: number; cache_read_input_tokens?: number; cache_creation_input_tokens?: number } } = {};
  for (const line of out.split("\n")) {
    if (!line.startsWith("{")) continue;
    const ev = JSON.parse(line);
    if (ev.type === "assistant") {
      for (const c of ev.message?.content ?? []) {
        if (c.type === "tool_use") byTool[c.name.replace("mcp__fingertip__", "")] = (byTool[c.name.replace("mcp__fingertip__", "")] ?? 0) + 1;
      }
    }
    if (ev.type === "result") result = ev;
  }
  const answer = (result.result ?? "").trim();
  const u = result.usage ?? {};
  let pass = false;
  let error: string | undefined;
  try {
    pass = !result.is_error && answer.length > 0 && task.check(answer);
  } catch (e) {
    error = e instanceof Error ? e.message : String(e);
  }
  return {
    label, model, effort, task: task.id, pass, answer: answer.slice(0, 200),
    toolCalls: Object.values(byTool).reduce((a, b) => a + b, 0), byTool,
    turns: result.num_turns ?? 0,
    inputTokens: (u.input_tokens ?? 0) + (u.cache_read_input_tokens ?? 0) + (u.cache_creation_input_tokens ?? 0),
    outputTokens: u.output_tokens ?? 0,
    costUsd: result.total_cost_usd ?? 0,
    seconds: Math.round((Date.now() - started) / 1000),
    error: error ?? (proc.exitCode !== 0 ? `claude exited ${proc.exitCode}` : undefined),
  };
}

const [label, ...modelArgs] = process.argv.slice(2);
if (!label) throw new Error("usage: bun bench/run.ts <label> [model:effort ...]");
const models = (modelArgs.length ? modelArgs : ["claude-haiku-5-5:low", "claude-sonnet-5-5:medium"]).map((m) => {
  const [model, effort] = m.split(":");
  if (!model || !effort) throw new Error(`bad model spec ${m}, want model:effort`);
  return { model, effort };
});

const cwd = mkdtempSync(join(tmpdir(), "fingertip-bench-"));
const mcpConfig = join(cwd, "mcp.json");
writeFileSync(mcpConfig, JSON.stringify({ mcpServers: { fingertip: { type: "http", url: MCP_URL } } }));
const resultsDir = join(import.meta.dir, "results");
const transcripts = join(resultsDir, label);
mkdirSync(transcripts, { recursive: true });

const runs: Run[] = [];
for (const { model, effort } of models) {
  for (const task of tasks) {
    const r = await runOne(label, model, effort, task, cwd, mcpConfig, transcripts);
    runs.push(r);
    console.log(`${model}:${effort} ${task.id} ${r.pass ? "PASS" : "FAIL"} calls=${r.toolCalls} in=${r.inputTokens} out=${r.outputTokens} $${r.costUsd.toFixed(3)} ${r.seconds}s ${r.error ?? ""} | ${r.answer.replace(/\n/g, " ").slice(0, 80)}`);
  }
}
const file = join(resultsDir, `${label}.json`);
writeFileSync(file, JSON.stringify(runs, null, 2));
console.log(`saved ${file}`);
