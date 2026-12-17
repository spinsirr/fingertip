import { request } from "node:http";
import { savedConnection, tailAddress } from "./pairing.mjs";

export function connection({ FINGERTIP_PHONE_IP: ip, FINGERTIP_TOKEN: token }) {
  if (ip === undefined && token === undefined) return savedConnection();
  if (!tailAddress(ip) ||
      !/^[A-Za-z0-9_-]{32}$/.test(token ?? "")) {
    throw new Error("Set FINGERTIP_PHONE_IP and FINGERTIP_TOKEN from Direct MCP.");
  }
  return { ip, token };
}

function send(options, body) {
  return new Promise((resolve, reject) => {
    const req = request(options, async response => {
      try {
        response.setEncoding("utf8");
        let text = "";
        for await (const chunk of response) {
          text += chunk;
          if (text.length > 16 * 1024 * 1024) throw new Error("Oversized phone response");
        }
        resolve({ status: response.statusCode, session: response.headers["mcp-session-id"], text });
      } catch (error) {
        reject(error);
      }
    });
    req.on("error", reject);
    req.end(body);
  });
}

// One numeric destination. Never follow redirects or retry an ambiguous action.
export function exchange(ip, token, path, method, body, extra, transport = send) {
  return transport({
    hostname: ip, port: 8766, path, method, agent: false,
    headers: {
      Authorization: "Bearer " + token,
      Accept: "application/json",
      "Content-Type": "application/json",
      "Content-Length": Buffer.byteLength(body),
      ...extra,
    },
    signal: AbortSignal.timeout(method === "DELETE" ? 1500 : 60000),
  }, body);
}
