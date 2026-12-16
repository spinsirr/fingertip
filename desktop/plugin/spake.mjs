import { p256 } from "@noble/curves/nist.js";
import { createHash, createHmac, hkdfSync, pbkdf2Sync } from "node:crypto";

// RFC 9382, P-256, desktop A. Keep this in sync with Spake.kt and the Appendix B vectors.
const { Point } = p256;
const M = Point.fromHex("02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f");
const N = Point.fromHex("03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49");
const integer = bytes => BigInt("0x" + Buffer.from(bytes).toString("hex"));
const encode = p => Buffer.from(p.toBytes(false));

export function begin(code) {
  if (!/^[0-9]{6}$/.test(code)) throw new Error("Enter six digits.");
  const w = integer(pbkdf2Sync(code, "Fingertip-SPAKE2-v1", 100000, 48, "sha256")) % Point.Fn.ORDER;
  return calculate(w, integer(p256.utils.randomSecretKey()));
}

export function calculate(w, x) {
  const point = encode(Point.BASE.multiply(x).add(M.multiply(w)));
  return {
    point,
    confirm(a, b, peer) {
      if (peer.length !== 65 || peer[0] !== 4) throw new Error("Invalid point");
      const shared = Point.fromBytes(peer).subtract(N.multiply(w)).multiply(x);
      if (shared.is0()) throw new Error("Invalid shared point");
      const scalar = Buffer.from(w.toString(16).padStart(64, "0"), "hex");
      const transcript = Buffer.concat([Buffer.from(a), Buffer.from(b), point, peer, encode(shared), scalar].flatMap(value => {
        const size = Buffer.alloc(8);
        size.writeBigUInt64LE(BigInt(value.length));
        return [size, value];
      }));
      const ka = createHash("sha256").update(transcript).digest().subarray(16);
      const keys = Buffer.from(hkdfSync("sha256", ka, "", "ConfirmationKeys", 32));
      const proof = key => createHmac("sha256", key).update(transcript).digest();
      return { client: proof(keys.subarray(0, 16)), phone: proof(keys.subarray(16)) };
    },
  };
}
