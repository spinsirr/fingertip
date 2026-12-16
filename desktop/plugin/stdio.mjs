// Transport only. Android owns MCP initialization, tool discovery and execution.
import { request } from "node:http";
import { savedConnection, tailAddress } from "./pairing.mjs";
import { createInterface } from "node:readline";
import { pathToFileURL } from "node:url";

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

function client({ ip, token, accessToken }, transport = send) {
  let session;
  let version;
  async function exchange(method, body = "") {
    if (accessToken && method !== "DELETE") token = await accessToken();
    const headers = {
      Authorization: "Bearer " + token,
      Accept: "application/json, text/event-stream",
      "Content-Type": "application/json",
      "Content-Length": Buffer.byteLength(body),
    };
    if (method === "DELETE" && accessToken) headers["Fingertip-Retire-Token"] = "1";
    if (session) headers["Mcp-Session-Id"] = session;
    if (version) headers["MCP-Protocol-Version"] = version;
    // Direct numeric IP, no redirects, no retries on ambiguous action results.
    return transport({
      hostname: ip, port: 8766, path: "/mcp", method, headers, agent: false,
      signal: AbortSignal.timeout(method === "DELETE" ? 1500 : 60000),
    }, body);
  }
  return {
    async post(line) {
      const reply = await exchange("POST", line);
      if (reply.status === 202) return null;
      if (reply.status !== 200) throw new Error("Direct MCP connection rejected");
      const message = JSON.parse(reply.text);
      if (reply.session) {
        session = reply.session;
        version = message.result?.protocolVersion;
      }
      return message;
    },
    async close() {
      if (session) await exchange("DELETE").catch(() => {});
    },
  };
}

export async function relay(config, input, output, transport) {
  const mcp = client(config, transport);
  try {
    for await (const line of createInterface({ input, crlfDelay: Infinity })) {
      if (!line.trim()) continue;
      const message = await mcp.post(line);
      if (message) output.write(JSON.stringify(message) + "\n");
    }
  } finally {
    await mcp.close();
  }
}

// One command, one authenticated session. Never replay an ambiguous tool call.
export async function invoke(config, name, args = {}, transport) {
  const mcp = client(config, transport);
  const rpc = (id, method, params) => mcp.post(JSON.stringify({ jsonrpc: "2.0", id, method, params }));
  try {
    const version = "2025-11-25";
    const init = await rpc(1, "initialize", {
      protocolVersion: version, capabilities: {}, clientInfo: { name: "fingertip-cli", version: "0.3.0" },
    });
    if (init?.id !== 1 || init.result?.protocolVersion !== version || !init.result.capabilities?.tools) {
      throw new Error("Incompatible MCP server");
    }
    if (await rpc(undefined, "notifications/initialized") !== null) throw new Error("Unexpected notification reply");
    const reply = name === undefined ? await rpc(2, "tools/list") : await rpc(2, "tools/call", { name, arguments: args });
    if (reply?.id !== 2 || (!reply.result && !reply.error)) throw new Error("Invalid MCP reply");
    return reply;
  } finally {
    await mcp.close();
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    await relay(connection(process.env), process.stdin, process.stdout);
  } catch {
    console.error("Fingertip: check Tailscale and paired access. Run fingertip pair locally or check your manual token. Check the phone before repeating an action.");
    process.exitCode = 1;
  }
}
