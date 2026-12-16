import { afterAll, expect, test } from "bun:test";
import { createHmac, randomBytes } from "node:crypto";
import { mkdtempSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { startPhoneServer } from "../src/server.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "./loopback.ts";

const dir = mkdtempSync(join(tmpdir(), "fingertip-test-"));
const store = new DeviceStore(dir);
const phone = startPhoneServer({ network, port: 0, serverName: "test-mac", store });
afterAll(() => {
  phone.stop();
  rmSync(dir, { recursive: true });
});

type Msg = Record<string, unknown>;

/** Plays the phone side: queues frames, resolves the close event. */
async function connect(url = phone.url) {
  const ws = new WebSocket(url);
  const frames: Msg[] = [];
  const waiters: ((m: Msg) => void)[] = [];
  ws.onmessage = (e) => {
    const m = JSON.parse(String(e.data)) as Msg;
    const w = waiters.shift();
    if (w) w(m);
    else frames.push(m);
  };
  const closed = new Promise<number>((r) => (ws.onclose = (e) => r(e.code)));
  await new Promise((r) => (ws.onopen = r));
  return {
    ws,
    closed,
    next: () => (frames.length ? Promise.resolve(frames.shift()!) : new Promise<Msg>((r) => waiters.push(r))),
    send: (m: Msg) => ws.send(JSON.stringify(m)),
  };
}

const pairMsg = (token: string) => ({ type: "pair", token, deviceName: "Test", model: "m", androidSdk: 36 });

test("pair, reconnect with HMAC, command round trip, bad auth, reused token", async () => {
  const { token, dnsName } = JSON.parse(await phone.newPairingPayload()) as { token: string; dnsName: string };
  expect(dnsName).toBe(network.dnsName);

  const a = await connect();
  expect(await a.next()).toMatchObject({ type: "challenge", dnsName });
  a.send(pairMsg(token));
  const paired = await a.next();
  expect(paired.type).toBe("paired");
  const deviceId = paired.deviceId as string;
  const secret = paired.deviceSecret as string;
  expect(phone.connectedDeviceIds()).toEqual([deviceId]);
  expect(statSync(join(dir, "devices.json")).mode & 0o777).toBe(0o600);

  // The token is single use.
  const reuse = await connect();
  await reuse.next();
  reuse.send(pairMsg(token));
  expect(await reuse.next()).toEqual({ type: "error", code: "bad_token" });
  expect(await reuse.closed).toBe(4401);

  // Reconnect and answer the challenge. The new link replaces the old one.
  const b = await connect();
  const challenge = await b.next();
  expect(challenge.dnsName).toBe(dnsName);
  const mac = createHmac("sha256", Buffer.from(secret, "base64url")).update(String(challenge.nonce)).digest("hex");
  b.send({ type: "auth", deviceId, mac });
  expect(await b.next()).toEqual({ type: "ready" });
  expect(await a.closed).toBe(4000);

  const pending = phone.command("tap", { x: 1, y: 2 });
  const cmd = await b.next();
  expect(cmd).toMatchObject({ type: "cmd", name: "tap", args: { x: 1, y: 2 } });
  expect(cmd.controller).toEqual(expect.any(String));
  b.send({ type: "result", id: cmd.id, ok: true, data: {} });
  expect(await pending).toEqual({});

  const failing = phone.command("launch", { package: "x" });
  const cmd2 = await b.next();
  expect(cmd2.controller).toBe(cmd.controller);
  b.send({ type: "result", id: cmd2.id, ok: false, code: "not_installed", error: "No app x." });
  await expect(failing).rejects.toMatchObject({ code: "not_installed", message: "No app x." });

  // A dropped link fails the pending command at once.
  const dropped = phone.command("ui_tree");
  await b.next();
  b.ws.close();
  await expect(dropped).rejects.toMatchObject({ code: "disconnected" });
  await expect(phone.command("ui_tree")).rejects.toMatchObject({ code: "no_phone" });

  // Wrong HMAC.
  const c = await connect();
  const ch = await c.next();
  const wrong = createHmac("sha256", Buffer.from("AAAA", "base64url")).update(String(ch.nonce)).digest("hex");
  c.send({ type: "auth", deviceId, mac: wrong });
  expect(await c.next()).toEqual({ type: "error", code: "bad_auth" });
  expect(await c.closed).toBe(4401);
});

test("ready proves the Mac knows the device secret and binds both nonces and the MagicDNS name", async () => {
  const { token } = JSON.parse(await phone.newPairingPayload()) as { token: string };
  const first = await connect();
  await first.next();
  first.send(pairMsg(token));
  const { deviceId, deviceSecret } = await first.next();
  const key = Buffer.from(String(deviceSecret), "base64url");
  first.ws.close();
  await first.closed;

  const phoneNonce = randomBytes(32).toString("base64url");
  for (const invalid of [phoneNonce + "=", "a".repeat(43), phoneNonce.slice(1)]) {
    const bad = await connect();
    const { nonce } = await bad.next();
    const mac = createHmac("sha256", key).update(String(nonce)).digest("hex");
    bad.send({ type: "auth", deviceId, mac, phoneNonce: invalid });
    expect(await bad.closed).toBe(1002);
  }

  const reconnect = await connect();
  const { nonce } = await reconnect.next();
  const mac = createHmac("sha256", key).update(String(nonce)).digest("hex");
  reconnect.send({ type: "auth", deviceId, mac, phoneNonce });
  const proof = createHmac("sha256", key).update(`ready:${phoneNonce}:${nonce}:${network.dnsName}`).digest("hex");
  expect(await reconnect.next()).toEqual({ type: "ready", proof });
  reconnect.ws.close();
  await reconnect.closed;
});

test("the server checks the socket address before upgrade, APK download and every command", async () => {
  let allowed = true;
  let verified = true;
  const guarded = startPhoneServer({
    network: {
      ...network,
      async check(address) {
        if (!verified) throw new Error("Tailscale unavailable");
        return address === null || address === "100.64.0.5" || (address === network.host && allowed);
      },
    },
    port: 0,
    serverName: "test-mac",
    store,
  });
  try {
    const { token } = JSON.parse(await guarded.newPairingPayload()) as { token: string };
    const denied = await connect(guarded.url);
    await denied.next();
    allowed = false;
    denied.send(pairMsg(token));
    expect(await denied.closed).toBe(4403);

    allowed = true;
    const a = await connect(guarded.url);
    await a.next();
    a.send(pairMsg(token));
    expect((await a.next()).type).toBe("paired");

    allowed = false;
    await expect(guarded.command("ui_tree")).rejects.toMatchObject({ code: "disconnected" });
    expect(await a.closed).toBe(4403);
    expect(guarded.connectedDeviceIds()).toEqual([]);
    const headers = { "X-Forwarded-For": "100.64.0.5", "X-Real-IP": "100.64.0.5" };
    const url = `http://127.0.0.1:${guarded.port}`;
    for (const path of ["/ws", "/fingertip.apk"]) {
      expect((await fetch(url + path, { headers })).status).toBe(403);
    }
    verified = false;
    await expect(guarded.newPairingPayload()).rejects.toThrow("Tailscale unavailable");
    expect((await fetch(url + "/ws")).status).toBe(503);
    expect((await fetch(url + "/fingertip.apk", { method: "HEAD" })).status).toBe(503);
  } finally {
    guarded.stop();
  }
});
