import { afterAll, expect, test } from "bun:test";
import { createHmac } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { startMcpHttp } from "../src/mcp-http.ts";
import { PhoneError } from "../src/errors.ts";
import { startPhoneServer } from "../src/server.ts";
import { DeviceStore } from "../src/store.ts";
import { network } from "./loopback.ts";

const dir = mkdtempSync(join(tmpdir(), "fingertip-multi-test-"));
const store = new DeviceStore(dir);
const phone = startPhoneServer({ network, port: 0, serverName: "test-mac", store });
const mcp = startMcpHttp({ port: 0, phone, store });
afterAll(async () => {
  phone.stop();
  await mcp.stop();
  rmSync(dir, { recursive: true });
});

type Msg = Record<string, unknown>;
type Credentials = { deviceId: string; secret: string };

/** A fake phone. It pairs, or authenticates with `creds`, and answers each command with its own name. */
async function fakePhone(name: string, creds?: Credentials) {
  const ws = new WebSocket(phone.url);
  const held: Msg[] = [];
  const state = { hold: false };
  const token = creds ? null : (JSON.parse(await phone.newPairingPayload()) as { token: string }).token;
  const answer = (m: Msg) => {
    const data = m.name === "ui_tree" ? { tree: `tree of ${name}` } : { from: name };
    ws.send(JSON.stringify({ type: "result", id: m.id, ok: true, data }));
  };
  let resolveReady: (c: Credentials) => void;
  const ready = new Promise<Credentials>((r) => (resolveReady = r));
  ws.onmessage = (e) => {
    const m = JSON.parse(String(e.data)) as Msg;
    if (m.type === "challenge") {
      if (creds) {
        const mac = createHmac("sha256", Buffer.from(creds.secret, "base64url")).update(String(m.nonce)).digest("hex");
        ws.send(JSON.stringify({ type: "auth", deviceId: creds.deviceId, mac }));
      } else {
        ws.send(JSON.stringify({ type: "pair", token, deviceName: name, model: "m", androidSdk: 36 }));
      }
    } else if (m.type === "paired") {
      resolveReady({ deviceId: String(m.deviceId), secret: String(m.deviceSecret) });
    } else if (m.type === "ready") {
      resolveReady(creds!);
    } else if (m.type === "cmd") {
      if (state.hold) held.push(m);
      else answer(m);
    }
  };
  const closed = new Promise<number>((r) => (ws.onclose = (e) => r(e.code)));
  const { deviceId, secret } = await ready;
  return {
    ws,
    closed,
    state,
    held,
    deviceId,
    secret,
    /** Answers the held commands and stops holding. */
    release: () => {
      state.hold = false;
      for (const m of held.splice(0)) answer(m);
    },
  };
}

async function deviceError(p: Promise<unknown>): Promise<PhoneError> {
  try {
    await p;
  } catch (e) {
    if (e instanceof PhoneError) return e;
    throw e;
  }
  throw new Error("expected a PhoneError");
}

test("two phones stay connected, route by name, id and prefix, and reconnect or unpair alone", async () => {
  expect((await deviceError(phone.command("list_apps"))).code).toBe("no_phone");

  const a = await fakePhone("Pixel 8");
  expect(await phone.command("list_apps")).toEqual({ from: "Pixel 8" });
  const b = await fakePhone("REDMI Turbo 4 Pro");
  expect(phone.connectedDeviceIds().sort()).toEqual([a.deviceId, b.deviceId].sort());

  const many = await deviceError(phone.command("list_apps"));
  expect(many.code).toBe("ambiguous_device");
  expect(many.message).toBe(
    `More than one phone is connected. Give device as a name or id: Pixel 8 (${a.deviceId}), REDMI Turbo 4 Pro (${b.deviceId}).`,
  );

  expect(await phone.command("list_apps", {}, "pixel 8")).toEqual({ from: "Pixel 8" });
  expect(await phone.command("list_apps", {}, b.deviceId)).toEqual({ from: "REDMI Turbo 4 Pro" });
  expect(await phone.command("list_apps", {}, a.deviceId.slice(0, 8))).toEqual({ from: "Pixel 8" });

  const unknown = await deviceError(phone.command("list_apps", {}, "Galaxy"));
  expect(unknown.code).toBe("unknown_device");
  expect(unknown.message).toBe(
    `No paired phone matches "Galaxy". Paired phones: Pixel 8 (${a.deviceId}), REDMI Turbo 4 Pro (${b.deviceId}).`,
  );
  // The empty string is a prefix of every id.
  expect((await deviceError(phone.command("list_apps", {}, ""))).code).toBe("ambiguous_device");

  // A reconnect of A replaces only A's link and fails only A's pending command.
  a.state.hold = true;
  b.state.hold = true;
  const onA = phone.command("ui_tree", {}, a.deviceId).catch((e: Error) => e.message);
  const onB = phone.command("ui_tree", {}, b.deviceId);
  while (a.held.length === 0 || b.held.length === 0) await Bun.sleep(5);
  const a2 = await fakePhone("Pixel 8", a);
  expect(await a.closed).toBe(4000);
  expect(await onA).toBe("A newer phone connection replaced this one.");
  expect(b.ws.readyState).toBe(WebSocket.OPEN);
  expect(phone.connectedDeviceIds().sort()).toEqual([a.deviceId, b.deviceId].sort());
  b.release();
  expect(await onB).toEqual({ tree: "tree of REDMI Turbo 4 Pro" });
  expect(await phone.command("list_apps", {}, a.deviceId)).toEqual({ from: "Pixel 8" });

  // Unpair A: A's link closes, B stays and becomes the only phone.
  expect(phone.unpair(a.deviceId)).toBe(true);
  expect(await a2.closed).toBe(4401);
  expect(phone.connectedDeviceIds()).toEqual([b.deviceId]);
  expect(b.ws.readyState).toBe(WebSocket.OPEN);
  expect(await phone.command("list_apps")).toEqual({ from: "REDMI Turbo 4 Pro" });
  expect((await deviceError(phone.command("list_apps", {}, "Pixel 8"))).code).toBe("unknown_device");

  // A paired phone that is offline.
  b.ws.close();
  await b.closed;
  while (phone.connectedDeviceIds().length > 0) await Bun.sleep(5);
  const offline = await deviceError(phone.command("list_apps", {}, "redmi turbo 4 pro"));
  expect(offline.code).toBe("not_connected");
  expect(offline.message).toBe(`REDMI Turbo 4 Pro (${b.deviceId}) is not connected. Call phone_status.`);
  expect((await deviceError(phone.command("list_apps"))).code).toBe("no_phone");
  phone.unpair(b.deviceId);
});

test("phone_status lists each device; tools take device", async () => {
  const a = await fakePhone("Pixel 8");
  const b = await fakePhone("REDMI Turbo 4 Pro");
  b.ws.close();
  await b.closed;
  while (phone.connectedDeviceIds().length > 1) await Bun.sleep(5);

  const c = new Client({ name: "test", version: "0" });
  await c.connect(new StreamableHTTPClientTransport(new URL(mcp.url)));
  const call = async (name: string, args: Record<string, unknown> = {}) => {
    const r = (await c.callTool({ name, arguments: args })) as { isError?: boolean; content: { text: string }[] };
    return { isError: r.isError ?? false, text: r.content[0]!.text };
  };

  const status = JSON.parse((await call("phone_status")).text) as { devices: Msg[] };
  expect(status.devices).toEqual([
    { name: "Pixel 8", deviceId: a.deviceId, connected: true, model: "m", androidSdk: 36, pairedAt: expect.any(String) },
    {
      name: "REDMI Turbo 4 Pro",
      deviceId: b.deviceId,
      connected: false,
      model: "m",
      androidSdk: 36,
      pairedAt: expect.any(String),
    },
  ]);

  expect(await call("phone_ui_tree")).toEqual({ isError: false, text: "tree of Pixel 8" });
  expect(await call("phone_ui_tree", { device: "PIXEL 8" })).toEqual({ isError: false, text: "tree of Pixel 8" });
  expect(await call("phone_list_apps", { device: "redmi turbo 4 pro" })).toEqual({
    isError: true,
    text: `not_connected: REDMI Turbo 4 Pro (${b.deviceId}) is not connected. Call phone_status.`,
  });
  await c.close();
});
