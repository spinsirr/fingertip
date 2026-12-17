import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const bridge = fileURLToPath(new URL("./bridge.mjs", import.meta.url));

test("the menu only receives phone details and cannot replace another pairing without confirmation", t => {
  const home = mkdtempSync(join(tmpdir(), "fingertip-menu-"));
  t.after(() => rmSync(home, { recursive: true, force: true }));
  const dir = join(home, ".fingertip");
  mkdirSync(dir, { mode: 0o700 });
  const file = join(dir, "paired-phone.json");
  const phone = { ip: "100.64.0.4", name: "Android", id: "original" };
  const data = JSON.stringify({ phone, privateKey: "private test field" });
  writeFileSync(file, data, { mode: 0o600 });

  function request(input, args = []) {
    // Deny child processes so the test cannot query the user's Tailscale network.
    const flag = process.allowedNodeEnvironmentFlags.has("--permission") ? "--permission" : "--experimental-permission";
    const run = spawnSync(process.execPath, [flag, "--allow-fs-read=*", bridge, ...args], {
      env: { HOME: home, USERPROFILE: home, NODE_NO_WARNINGS: "1" }, input, encoding: "utf8",
    });
    assert.equal(run.status, 0);
    assert.equal(run.stderr, "");
    return JSON.parse(run.stdout);
  }

  assert.deepEqual(request('{"action":"status"}'), { state: "unavailable", phone, phones: [] });
  const other = { ...phone, id: "different" };
  const pair = JSON.stringify({ action: "pair", phone: other, code: "001234" });
  assert.deepEqual(request(pair), { state: "failed", phone });
  const stale = JSON.stringify({ ...JSON.parse(pair), replace: other });
  assert.deepEqual(request(stale), { state: "failed", phone });
  assert.deepEqual(request(pair, ["invalid-argument"]), { state: "failed" });
  assert.deepEqual(request("private malformed input"), { state: "failed" });
  assert.equal(readFileSync(file, "utf8"), data);
});
