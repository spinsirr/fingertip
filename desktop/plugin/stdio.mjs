// Transport only. Android owns MCP initialization, tool discovery and execution.
import { request } from "node:http";
import { isIPv4 } from "node:net";
import { createInterface } from "node:readline";
import { pathToFileURL } from "node:url";

export function connection({ FINGERTIP_PHONE_IP: ip, FINGERTIP_TOKEN: token }) {
  const [first, second] = (ip ?? "").split(".").map(Number);
  if (!isIPv4(ip ?? "") || first !== 100 || second < 64 || second > 127 ||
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
        for await (const chunk of response) text += chunk;
        resolve({ status: response.statusCode, session: response.headers["mcp-session-id"], text });
      } catch (error) {
        reject(error);
      }
    });
    req.on("error", reject);
    req.end(body);
  });
}

export async function relay({ ip, token }, input, output, transport = send) {
  let session;
  let version;
  function exchange(method, body = "") {
    const headers = {
      Authorization: "Bearer " + token,
      Accept: "application/json, text/event-stream",
      "Content-Type": "application/json",
      "Content-Length": Buffer.byteLength(body),
    };
    if (session) headers["Mcp-Session-Id"] = session;
    if (version) headers["MCP-Protocol-Version"] = version;
    // Direct numeric IP, no redirects, no retries on ambiguous action results.
    return transport({
      hostname: ip, port: 8766, path: "/mcp", method, headers, agent: false,
      signal: AbortSignal.timeout(method === "DELETE" ? 1500 : 60000),
    }, body);
  }
  try {
    for await (const line of createInterface({ input, crlfDelay: Infinity })) {
      if (!line.trim()) continue;
      const reply = await exchange("POST", line);
      if (reply.status === 202) continue;
      if (reply.status !== 200) throw new Error("Direct MCP connection rejected");
      const message = JSON.parse(reply.text);
      if (reply.session) {
        session = reply.session;
        version = message.result?.protocolVersion;
      }
      output.write(JSON.stringify(message) + "\n");
    }
  } finally {
    if (session) await exchange("DELETE").catch(() => {});
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    await relay(connection(process.env), process.stdin, process.stdout);
  } catch {
    console.error("Fingertip: check Tailscale, Direct MCP, FINGERTIP_PHONE_IP and FINGERTIP_TOKEN. Check the phone before repeating an action.");
    process.exitCode = 1;
  }
}
