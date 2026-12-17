import { execFileSync } from "node:child_process";
import { createPublicKey, generateKeyPairSync, randomBytes, sign, timingSafeEqual, verify } from "node:crypto";
import { mkdirSync, readFileSync, renameSync, statSync, writeFileSync } from "node:fs";
import { request } from "node:http";
import { isIPv4 } from "node:net";
import { homedir, hostname } from "node:os";
import { join } from "node:path";

export function tailAddress(ip) {
  if (typeof ip !== "string" || !isIPv4(ip)) return false;
  const [first, second] = ip.split(".").map(Number);
  return first === 100 && second >= 64 && second <= 127;
}

const cleanName = name => String(name || "Computer").replace(/[^A-Za-z0-9_.-]/g, "_").slice(0, 64);

export function phones(status) {
  const result = [];
  for (const peer of Object.values(status.Peer ?? {})) {
    const ip = peer.TailscaleIPs?.find(tailAddress);
    if (!ip || peer.OS?.toLowerCase() !== "android" || peer.Online !== true || peer.Expired || peer.ShareeNode) continue;
    result.push({ ip, name: cleanName(peer.HostName || "Android"), id: peer.ID });
  }
  return result.sort((a, b) => a.name.localeCompare(b.name));
}

export function discoveryStatus() {
  const commands = ["tailscale"];
  if (process.platform === "darwin") commands.push("/Applications/Tailscale.app/Contents/MacOS/Tailscale");
  for (const bin of commands) {
    try {
      const status = JSON.parse(execFileSync(bin, ["status", "--json"], {
        timeout: 5000, maxBuffer: 8 * 1024 * 1024, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"],
      }));
      return { running: status.BackendState === "Running", phones: phones(status) };
    } catch { /* The user can select a numeric address when the CLI is unavailable. */ }
  }
  return null;
}

export function discover() {
  return discoveryStatus()?.phones ?? [];
}

function post(ip, path, json) {
  if (!tailAddress(ip)) throw new Error("Expected Tailscale IPv4");
  const body = JSON.stringify(json);
  return new Promise((resolve, reject) => {
    const req = request({
      hostname: ip, port: 8766, path, method: "POST", agent: false, signal: AbortSignal.timeout(12000),
      headers: { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(body) },
    }, async res => {
      try {
        let text = "";
        res.setEncoding("utf8");
        for await (const chunk of res) {
          text += chunk;
          if (text.length > 4096) throw new Error("Oversized authentication response");
        }
        if (res.statusCode !== 200) throw new Error("Authentication refused", { cause: "refused" });
        resolve(JSON.parse(text));
      } catch (error) { reject(error); }
    });
    req.on("error", reject);
    req.end(body);
  });
}

function publicKey(raw) {
  const key = createPublicKey({ key: Buffer.from(raw, "base64url"), type: "spki", format: "der" });
  if (key.asymmetricKeyDetails?.namedCurve !== "prime256v1" ||
      key.export({ type: "spki", format: "der" }).toString("base64url") !== raw) throw new Error("Invalid device key");
  return key;
}

export async function pair(phone, code, exchange = post) {
  const { begin } = await import("./spake.mjs");
  const { privateKey, publicKey: pub } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const key = pub.export({ type: "spki", format: "der" }).toString("base64url");
  const name = cleanName(hostname());
  const attempt = begin(code);
  const reply = await exchange(phone.ip, "/pair/start", { name, key, point: attempt.point.toString("base64url") });
  publicKey(reply.key);
  const proof = attempt.confirm("ft1:desktop:" + name + ":" + key, "ft1:phone:" + phone.ip + ":" + reply.key,
    Buffer.from(reply.point, "base64url"));
  const finish = await exchange(phone.ip, "/pair/finish", { id: reply.id, proof: proof.client.toString("base64url") });
  if (!timingSafeEqual(proof.phone, Buffer.from(finish.proof, "base64url"))) throw new Error("Invalid phone proof");
  return { phone, phoneKey: reply.key, key, privateKey: privateKey.export({ type: "pkcs8", format: "pem" }) };
}

// Each adapter process has its own short-lived access token. Never retry a tool after a failed request.
export function credentials(record, exchange = post, now = Date.now) {
  const ip = record.phone.ip;
  if (!tailAddress(ip)) throw new Error("Invalid phone address");
  const trusted = publicKey(record.phoneKey);
  let expires = 0, token;
  return { ip, async accessToken() {
    if (now() < expires) return token;
    const nonce = randomBytes(24).toString("base64url");
    const c = await exchange(ip, "/auth/challenge", { key: record.key, nonce });
    if (!/^[a-zA-Z0-9_-]{32}$/.test(c.nonce)) throw new Error("Bad challenge");
    const text = ["ft1", ip, record.phoneKey, record.key, nonce, c.nonce].join(":");
    if (!verify("sha256", Buffer.from("phone:" + text), trusted, Buffer.from(c.signature, "base64url"))) {
      throw new Error("Phone identity changed");
    }
    const signature = sign("sha256", Buffer.from("desktop:" + text), record.privateKey).toString("base64url");
    const reply = await exchange(ip, "/auth/token", { nonce: c.nonce, signature });
    if (!/^[a-zA-Z0-9_-]{32}$/.test(reply.token) || reply.expiresIn !== 3600) throw new Error("Bad token");
    token = reply.token;
    expires = now() + 3500000;
    return token;
  } };
}

const directory = join(homedir(), ".fingertip");
const file = join(directory, "paired-phone.json");

export function savePhone(record) {
  mkdirSync(directory, { recursive: true, mode: 0o700 });
  const tmp = file + "." + randomBytes(12).toString("hex");
  writeFileSync(tmp, JSON.stringify(record), { flag: "wx", mode: 0o600 });
  renameSync(tmp, file);
}

export function savedPairing() {
  if (process.platform !== "win32" && (statSync(file).mode & 0o077)) throw new Error("Unsafe key file permissions");
  return JSON.parse(readFileSync(file, "utf8"));
}

export function savedConnection() {
  const record = savedPairing();
  if (record.phone.id) {
    const current = discover().find(p => p.id === record.phone.id);
    if (!current) throw new Error("Paired Tailscale device offline");
    record.phone = current;
  }
  return credentials(record);
}
