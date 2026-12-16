import { createHash, createHmac, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";
import type { ServerWebSocket } from "bun";
import { z } from "zod";
import { PhoneError } from "./errors.ts";
import type { Device, DeviceStore } from "./store.ts";
import type { Tailnet } from "./tailnet.ts";

const TOKEN_TTL_MS = 5 * 60_000;
const COMMAND_TIMEOUT_MS = 15_000;
const PING_MS = 20_000;
const AUTH_TIMEOUT_MS = 10_000;

const incoming = z.discriminatedUnion("type", [
  z.object({
    type: z.literal("pair"),
    token: z.string(),
    deviceName: z.string(),
    model: z.string(),
    androidSdk: z.number(),
  }),
  z.object({
    type: z.literal("auth"),
    deviceId: z.string(),
    mac: z.string(),
    phoneNonce: z.string().length(43).refine((s) => Buffer.from(s, "base64url").toString("base64url") === s).optional(),
  }),
  z.object({
    type: z.literal("result"),
    id: z.string(),
    ok: z.boolean(),
    data: z.unknown().optional(),
    code: z.string().optional(),
    error: z.string().optional(),
  }),
]);

type Pending = {
  resolve: (data: unknown) => void;
  reject: (error: Error) => void;
  timer: Timer;
};
type Link = { ws: ServerWebSocket<SocketData>; deviceId: string; pending: Map<string, Pending> };
type SocketData = { address: string; nonce: string; link: Link | null; authTimer: Timer | null; authenticating: boolean };

export type PhoneServerOptions = {
  network: Tailnet;
  /** 0 picks a free port. */
  port: number;
  serverName: string;
  store: DeviceStore;
  /** APK file served at APK_URL_PATH. It is read on each request, so a rebuild needs no restart. */
  apkPath?: string;
};

export const APK_URL_PATH = "/fingertip.apk";

export type PhoneServer = ReturnType<typeof startPhoneServer>;

const nameList = (devices: Device[]): string =>
  devices.length ? devices.map((d) => `${d.deviceName} (${d.deviceId})`).join(", ") : "none";

const b64url = (bytes: number): string => randomBytes(bytes).toString("base64url");

// Hash first so both buffers have equal length and the compare is constant time.
function safeEqual(a: string, b: string): boolean {
  const ha = createHash("sha256").update(a).digest();
  const hb = createHash("sha256").update(b).digest();
  return timingSafeEqual(ha, hb);
}

export function startPhoneServer(opts: PhoneServerOptions) {
  const { store, network } = opts;
  const tokens = new Map<string, number>();
  const links = new Map<string, Link>();
  const directController = randomUUID();

  function failPending(link: Link, reason: string): void {
    for (const p of link.pending.values()) {
      clearTimeout(p.timer);
      p.reject(new PhoneError("disconnected", reason));
    }
    link.pending.clear();
  }

  function consumeToken(token: string): boolean {
    const now = Date.now();
    let found: string | null = null;
    for (const [t, expires] of tokens) {
      if (expires < now) tokens.delete(t);
      else if (safeEqual(t, token)) found = t;
    }
    if (found === null) return false;
    tokens.delete(found);
    return true;
  }

  function establish(ws: ServerWebSocket<SocketData>, deviceId: string): void {
    if (ws.data.authTimer) clearTimeout(ws.data.authTimer);
    const link: Link = { ws, deviceId, pending: new Map() };
    ws.data.link = link;
    const old = links.get(deviceId);
    if (old) {
      failPending(old, "A newer phone connection replaced this one.");
      old.ws.close(4000, "replaced");
    }
    links.set(deviceId, link);
    console.error(`[fingertip] device ${deviceId} connected`);
  }

  function reject(ws: ServerWebSocket<SocketData>, code: string): void {
    ws.send(JSON.stringify({ type: "error", code }));
    ws.close(4401, code);
  }

  async function allowedPeer(address: string): Promise<boolean> {
    try {
      return await network.check(address);
    } catch (e) {
      console.error("[fingertip] tailnet check failed", e instanceof Error ? e.message : e);
      return false;
    }
  }

  const server = Bun.serve<SocketData>({
    hostname: network.host,
    port: opts.port,
    async fetch(req, srv) {
      const path = new URL(req.url).pathname;
      const apkRequest = path === APK_URL_PATH && (req.method === "GET" || req.method === "HEAD");
      if (!apkRequest && path !== "/ws") return new Response("not found", { status: 404 });
      const address = srv.requestIP(req)?.address;
      // Setup and doctor check the APK from this computer.
      const localCheck = apkRequest && req.method === "HEAD" && address === network.host;
      try {
        if (!address || !(await network.check(localCheck ? null : address))) {
          return new Response("forbidden", { status: 403 });
        }
      } catch (e) {
        console.error("[fingertip] tailnet check failed", e instanceof Error ? e.message : e);
        return new Response("cannot verify tailnet", { status: 503 });
      }
      if (apkRequest) {
        const apk = opts.apkPath === undefined ? null : Bun.file(opts.apkPath);
        if (apk === null || !(await apk.exists())) return new Response("no APK to serve", { status: 404 });
        return new Response(req.method === "HEAD" ? null : apk, {
          headers: {
            "content-type": "application/vnd.android.package-archive",
            "content-disposition": 'attachment; filename="fingertip.apk"',
            "content-length": String(apk.size),
          },
        });
      }
      const data: SocketData = { address, nonce: b64url(32), link: null, authTimer: null, authenticating: false };
      if (srv.upgrade(req, { data })) return undefined;
      return new Response("websocket upgrade required", { status: 426 });
    },
    websocket: {
      sendPings: false,
      open(ws) {
        ws.data.authTimer = setTimeout(() => ws.close(4408, "auth timeout"), AUTH_TIMEOUT_MS);
        ws.send(JSON.stringify({ type: "challenge", nonce: ws.data.nonce, dnsName: network.dnsName }));
      },
      async message(ws, raw) {
        if (typeof raw !== "string") return ws.close(1003, "text frames only");
        let msg: z.infer<typeof incoming>;
        try {
          msg = incoming.parse(JSON.parse(raw));
        } catch (e) {
          console.error("[fingertip] bad frame:", e instanceof Error ? e.message : e);
          return ws.close(1002, "bad frame");
        }
        const link = ws.data.link;
        if (link) {
          if (msg.type !== "result") return ws.close(1002, "unexpected message");
          const p = link.pending.get(msg.id);
          if (!p) return;
          link.pending.delete(msg.id);
          clearTimeout(p.timer);
          if (msg.ok) p.resolve(msg.data ?? {});
          else if (msg.code === undefined) {
            p.reject(new PhoneError("internal", `The phone sent an error without a code: ${msg.error ?? "no message"}.`));
          } else p.reject(new PhoneError(msg.code, msg.error ?? "The phone sent no message."));
          return;
        }
        if (msg.type === "result" || ws.data.authenticating) return ws.close(1002, "unexpected message");
        ws.data.authenticating = true;
        // The tailnet can change while the phone answers the challenge.
        if (!(await allowedPeer(ws.data.address))) return ws.close(4403, "tailnet check failed");
        if (ws.readyState !== WebSocket.OPEN) return;
        if (msg.type === "pair") {
          if (!consumeToken(msg.token)) return reject(ws, "bad_token");
          const deviceId = randomUUID();
          const secret = b64url(32);
          store.add({
            deviceId,
            secret,
            deviceName: msg.deviceName,
            model: msg.model,
            androidSdk: msg.androidSdk,
            pairedAt: new Date().toISOString(),
          });
          ws.send(
            JSON.stringify({ type: "paired", deviceId, deviceSecret: secret, serverName: opts.serverName }),
          );
          establish(ws, deviceId);
        } else {
          const device = store.get(msg.deviceId);
          if (!device) return reject(ws, "bad_auth");
          const key = Buffer.from(device.secret, "base64url");
          const expected = createHmac("sha256", key).update(ws.data.nonce).digest("hex");
          if (!safeEqual(expected, msg.mac)) return reject(ws, "bad_auth");
          const proof = msg.phoneNonce === undefined
            ? undefined
            : createHmac("sha256", key)
                .update(`ready:${msg.phoneNonce}:${ws.data.nonce}:${network.dnsName}`)
                .digest("hex");
          ws.send(JSON.stringify({ type: "ready", proof }));
          establish(ws, device.deviceId);
        }
      },
      close(ws) {
        if (ws.data.authTimer) clearTimeout(ws.data.authTimer);
        const link = ws.data.link;
        if (!link) return;
        failPending(link, "The phone disconnected.");
        if (links.get(link.deviceId) === link) links.delete(link.deviceId);
        console.error(`[fingertip] device ${link.deviceId} disconnected`);
      },
    },
  });

  async function verify(link: Link): Promise<boolean> {
    const allowed = await allowedPeer(link.ws.data.address);
    if (links.get(link.deviceId) !== link) return false;
    if (!allowed) {
      links.delete(link.deviceId);
      failPending(link, "Cannot verify the phone on this tailnet.");
      link.ws.close(4403, "tailnet check failed");
    }
    return allowed;
  }

  const pinger = setInterval(() => {
    for (const link of links.values()) {
      void verify(link).then((allowed) => { if (allowed) link.ws.ping(); });
    }
  }, PING_MS);

  /** Picks the link for a command: by id, name, or id prefix; with no device, the only connected phone. */
  function pick(device: string | undefined): Link {
    if (device === undefined) {
      const connected = [...links.values()];
      if (connected.length === 1) return connected[0]!;
      if (connected.length === 0) throw new PhoneError("no_phone", "No phone is connected.");
      const devices = store.list().filter((d) => links.has(d.deviceId));
      throw new PhoneError(
        "ambiguous_device",
        `More than one phone is connected. Give device as a name or id: ${nameList(devices)}.`,
      );
    }
    const paired = store.list();
    const wanted = device.toLowerCase();
    const byId = paired.filter((d) => d.deviceId === device);
    const byName = paired.filter((d) => d.deviceName.toLowerCase() === wanted);
    const byPrefix = paired.filter((d) => d.deviceId.startsWith(device));
    const matches = byId.length ? byId : byName.length ? byName : byPrefix;
    if (matches.length === 0) {
      throw new PhoneError("unknown_device", `No paired phone matches "${device}". Paired phones: ${nameList(paired)}.`);
    }
    if (matches.length > 1) {
      throw new PhoneError(
        "ambiguous_device",
        `"${device}" matches more than one paired phone. Give the device id: ${nameList(matches)}.`,
      );
    }
    const match = matches[0]!;
    const link = links.get(match.deviceId);
    if (!link) {
      throw new PhoneError("not_connected",`${nameList([match])} is not connected. Call phone_status.`);
    }
    return link;
  }

  const port = server.port as number;
  const url = `ws://${network.host}:${port}/ws`;

  return {
    port,
    url,
    serverName: opts.serverName,

    /** Makes a single-use token valid for 5 minutes and returns the QR payload. */
    async newPairingPayload(): Promise<string> {
      if (!(await network.check(null))) throw new Error("Cannot verify this computer on Tailscale.");
      const token = b64url(32);
      tokens.set(token, Date.now() + TOKEN_TTL_MS);
      return JSON.stringify({ v: 2, url, token, name: opts.serverName, dnsName: network.dnsName });
    },

    connectedDeviceIds(): string[] {
      return [...links.keys()];
    },

    /**
     * `device` is a device id, a name (case-insensitive), or a unique id prefix. Without it, the only connected phone.
     * `client` is the MCP client name of the agent; the phone shows it in its activity list.
     * `controller` identifies the MCP session that requests control of the phone.
     */
    async command(
      name: string,
      args: Record<string, unknown> = {},
      device?: string,
      timeoutMs = COMMAND_TIMEOUT_MS,
      client?: string,
      controller = directController,
    ): Promise<unknown> {
      const link = pick(device);
      if (!(await verify(link)) || links.get(link.deviceId) !== link) {
        throw new PhoneError("disconnected", "The phone connection changed or failed the tailnet check.");
      }
      const id = randomUUID();
      return new Promise((resolve, rej) => {
        const timer = setTimeout(() => {
          link.pending.delete(id);
          rej(new PhoneError("timeout", `The phone did not answer ${name} in ${timeoutMs / 1000} s.`));
        }, timeoutMs);
        link.pending.set(id, { resolve, reject: rej, timer });
        link.ws.send(JSON.stringify({ type: "cmd", id, name, args, client, controller }));
      });
    },

    /** Removes the device from the store and closes its link. */
    unpair(deviceId: string): boolean {
      const removed = store.remove(deviceId);
      const link = links.get(deviceId);
      if (link) {
        links.delete(deviceId);
        link.ws.close(4401, "unpaired");
      }
      return removed;
    },

    stop(): void {
      clearInterval(pinger);
      for (const link of links.values()) failPending(link, "The Fingertip server stopped.");
      links.clear();
      for (const t of tokens.keys()) tokens.delete(t);
      void server.stop(true);
    },
  };
}
