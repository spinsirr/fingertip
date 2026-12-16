import { test } from "node:test";
import assert from "node:assert/strict";
import { calculate, begin } from "./plugin/spake.mjs";
import { phones, credentials } from "./plugin/pairing.mjs";
import { generateKeyPairSync, randomBytes, sign, verify } from "node:crypto";

test("discovery only lists online Android peers on the private network", () => {
  const ok = { ID: "node-a", Online: true, OS: "android", HostName: "Test", DNSName: "test.ts.net.", TailscaleIPs: ["fd::1", "100.66.1.1"] };
  const peers = [ok, { ...ok, Online: false }, { ...ok, OS: "linux", HostName: "android" }, { ...ok, OS: undefined }, { ...ok, Expired: true },
    { ...ok, ShareeNode: true }, { ...ok, TailscaleIPs: ["192.168.1.1"] }];
  assert.deepEqual(phones({ Peer: peers }), [{ name: "Test", ip: "100.66.1.1", id: "node-a" }]);
});

test("SPAKE2 matches RFC 9382 Appendix B", () => {
  const a = calculate(0x2ee57912099d31560b3a44b1184b9b4866e904c49d12ac5042c97dca461b1a5fn,
    0x43dd0fd7215bdcb482879fca3220c6a968e66d70b1356cac18bb26c84a78d729n);
  const b = Buffer.from("0406557e482bd03097ad0cbaa5df82115460d951e3451962f1eaf4367a420676d09857ccbc522686c83d1852abfa8ed6e4a1155cf8f1543ceca528afb591a1e0b7", "hex");
  const proof = a.confirm("server", "client", b);
  assert.equal(proof.client.toString("hex"), "58ad4aa88e0b60d5061eb6b5dd93e80d9c4f00d127c65b3b35b1b5281fee38f0");
  assert.equal(proof.phone.toString("hex"), "d3e2e547f1ae04f2dbdbf0fc4b79f8ecff2dff314b5d32fe9fcef2fb26dc459b");
  assert.throws(() => begin("12345"));
  assert.throws(() => begin("abcdef"));
  assert.equal(begin("001234").point.length, 65);
});

test("pin the phone, sign challenges and renew before expiry", async () => {
  const generate = () => generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const encode = pair => pair.publicKey.export({ type: "spki", format: "der" }).toString("base64url");
  const phone = generate(), desktop = generate();
  const record = { phone: { ip: "100.66.1.1" }, key: encode(desktop), privateKey: desktop.privateKey, phoneKey: encode(phone) };
  let now = 0, count = 0, text;
  const client = credentials(record, async (_, path, body) => {
    if (path === "/auth/challenge") {
      const nonce = randomBytes(24).toString("base64url");
      text = ["ft1", record.phone.ip, record.phoneKey, body.key, body.nonce, nonce].join(":");
      return { nonce, signature: sign("sha256", Buffer.from("phone:" + text), phone.privateKey).toString("base64url") };
    }
    assert.equal(path, "/auth/token");
    assert.ok(verify("sha256", Buffer.from("desktop:" + text), desktop.publicKey, Buffer.from(body.signature, "base64url")));
    count++;
    return { token: randomBytes(24).toString("base64url"), expiresIn: 3600 };
  }, () => now);
  const first = await client.accessToken();
  assert.equal(first, await client.accessToken());
  now = 3500000;
  assert.notEqual(first, await client.accessToken());
  now *= 2;
  phone.privateKey = generate().privateKey;
  await assert.rejects(client.accessToken(), /identity changed/);
  assert.equal(count, 2);
});
