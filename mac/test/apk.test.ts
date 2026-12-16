import { afterAll, expect, test } from "bun:test";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { startPhoneServer } from "../src/server.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "./loopback.ts";

const dir = mkdtempSync(join(tmpdir(), "fingertip-apk-test-"));
const apk = join(dir, "app.apk");
writeFileSync(apk, "PK-fake-apk");
writeFileSync(join(dir, "secret.txt"), "no");
const store = new DeviceStore(dir);
const withApk = startPhoneServer({ network, port: 0, serverName: "t", store, apkPath: apk });
const noApk = startPhoneServer({ network, port: 0, serverName: "t", store });
const missing = startPhoneServer({ network, port: 0, serverName: "t", store, apkPath: join(dir, "gone.apk") });
afterAll(() => {
  withApk.stop();
  noApk.stop();
  missing.stop();
  rmSync(dir, { recursive: true });
});

const at = (s: { port: number }, path: string, init?: RequestInit) => fetch(`http://127.0.0.1:${s.port}${path}`, init);

test("serves the APK with the Android content type", async () => {
  const res = await at(withApk, "/fingertip.apk");
  expect(res.status).toBe(200);
  expect(res.headers.get("content-type")).toBe("application/vnd.android.package-archive");
  expect(res.headers.get("content-length")).toBe("11");
  expect(await res.text()).toBe("PK-fake-apk");
  const head = await at(withApk, "/fingertip.apk", { method: "HEAD" });
  expect(head.status).toBe(200);
  expect(await head.text()).toBe("");
});

test("serves nothing else from disk", async () => {
  for (const path of ["/secret.txt", "/app.apk", "/fingertip.apk/../secret.txt", "/"]) {
    expect((await at(withApk, path)).status).toBe(404);
  }
  expect((await at(withApk, "/fingertip.apk", { method: "POST" })).status).not.toBe(200);
});

test("answers 404 when no APK is set or the file is gone", async () => {
  expect((await at(noApk, "/fingertip.apk")).status).toBe(404);
  expect((await at(missing, "/fingertip.apk")).status).toBe(404);
});
