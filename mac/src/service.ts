import { existsSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { homedir } from "node:os";
import { dirname, join } from "node:path";

const LABEL = "dev.fingertip.server";
const plistPath = join(homedir(), "Library", "LaunchAgents", `${LABEL}.plist`);
const logPath = join(homedir(), ".fingertip", "server.log");
const domain = `gui/${process.getuid?.() ?? 501}`;

const esc = (s: string): string => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

function launchctl(...args: string[]): { ok: boolean; err: string } {
  const r = Bun.spawnSync(["launchctl", ...args], { stdout: "pipe", stderr: "pipe" });
  return { ok: r.exitCode === 0, err: r.stderr.toString().trim() };
}

export function plist(bun: string, script: string, env: Record<string, string> = {}): string {
  const args = [bun, "run", script, "serve"].map((a) => `    <string>${esc(a)}</string>`).join("\n");
  const vars = Object.entries(env)
    .map(([k, v]) => `    <key>${esc(k)}</key>\n    <string>${esc(v)}</string>`)
    .join("\n");
  const envBlock = vars === "" ? "" : `  <key>EnvironmentVariables</key>\n  <dict>\n${vars}\n  </dict>\n`;
  return `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>${LABEL}</string>
  <key>ProgramArguments</key>
  <array>
${args}
  </array>
${envBlock}  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <true/>
  <key>StandardOutPath</key>
  <string>${esc(logPath)}</string>
  <key>StandardErrorPath</key>
  <string>${esc(logPath)}</string>
</dict>
</plist>
`;
}

/** True when launchd has the service loaded. Read-only. */
export function serviceLoaded(): boolean {
  return launchctl("print", `${domain}/${LABEL}`).ok;
}

/** `env` is stored in the plist: the service runs without your shell environment. */
export function installService(script: string, env: Record<string, string> = {}): void {
  mkdirSync(dirname(plistPath), { recursive: true });
  mkdirSync(dirname(logPath), { recursive: true, mode: 0o700 });
  if (existsSync(plistPath)) launchctl("bootout", `${domain}/${LABEL}`);
  writeFileSync(plistPath, plist(process.execPath, script, env));
  const r = launchctl("bootstrap", domain, plistPath);
  if (!r.ok) throw new Error(`launchctl bootstrap failed: ${r.err}`);
  console.error(`fingertip: service installed (${plistPath}). Log: ${logPath}`);
}

export function uninstallService(): void {
  const r = launchctl("bootout", `${domain}/${LABEL}`);
  if (!r.ok && existsSync(plistPath)) console.error(`fingertip: launchctl bootout: ${r.err}`);
  rmSync(plistPath, { force: true });
  console.error("fingertip: service removed");
}
