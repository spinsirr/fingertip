import { mkdirSync, mkdtempSync, renameSync, rmSync } from "node:fs";
import { join, resolve } from "node:path";

process.chdir(resolve(import.meta.dir, ".."));
mkdirSync("dist", { recursive: true });
const stage = mkdtempSync(resolve("dist", "plugin-"));
try {
  const build = await Bun.build({ entrypoints: ["src/plugin.ts"], target: "bun", metafile: true });
  if (!build.success || !build.metafile || build.outputs.length !== 1) {
    throw new AggregateError(build.logs, "Expected one self-contained plugin bundle");
  }
  await Bun.write(join(stage, "server/fingertip.js"), build.outputs[0]!);
  const packages = new Set<string>();
  for (const file of Object.keys(build.metafile.inputs)) {
    const dir = file.match(/^(.*node_modules\/(?:@[^/]+\/)?[^/]+)\//)?.[1];
    if (dir) packages.add(dir);
  }
  if (!packages.size) throw new Error("Missing dependency metadata");
  const notices = [];
  for (const dir of [...packages].sort()) {
    const { name, version } = await Bun.file(join(dir, "package.json")).json();
    const license = await Bun.file(join(dir, "LICENSE")).text();
    notices.push(name + " " + version + "\n" + license.trim());
  }
  await Bun.write(join(stage, "THIRD_PARTY_LICENSES.txt"), notices.join("\n\n") + "\n");

  // Only copy known files. Creating a new archive avoids retaining old entries.
  for (const file of ["plugin.json", "mcp.json", "assets/icon.svg", "skills/get-started/SKILL.md"]) {
    await Bun.write(join(stage, file), Bun.file(join("plugin", file)));
  }
  for (const file of ["LICENSE", "PRIVACY.md", "TERMS.md"]) {
    await Bun.write(join(stage, file), Bun.file(join("..", file)));
  }
  const zip = Bun.spawnSync(["zip", "-qXr", "fingertip.zip", "plugin.json", "mcp.json", "assets",
    "skills", "server", "LICENSE", "PRIVACY.md", "TERMS.md", "THIRD_PARTY_LICENSES.txt"], { cwd: stage });
  if (!zip.success) throw new Error(zip.stderr.toString() || "Unable to create ZIP");
  renameSync(join(stage, "fingertip.zip"), "dist/fingertip.zip");
  console.log("Built dist/fingertip.zip");
} finally {
  rmSync(stage, { recursive: true, force: true });
}
