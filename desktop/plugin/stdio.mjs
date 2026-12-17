// Transport only. Android owns MCP initialization, tool discovery and execution.
import { connection, exchange } from "./transport.mjs";
import { createInterface } from "node:readline";
import { pathToFileURL } from "node:url";

function client({ ip, token, accessToken }, transport) {
  let session;
  let version;
  async function requestMcp(method, body = "") {
    if (accessToken && method !== "DELETE") token = await accessToken();
    const headers = { Accept: "application/json, text/event-stream" };
    if (method === "DELETE" && accessToken) headers["Fingertip-Retire-Token"] = "1";
    if (session) headers["Mcp-Session-Id"] = session;
    if (version) headers["MCP-Protocol-Version"] = version;
    return exchange(ip, token, "/mcp", method, body, headers, transport);
  }
  return {
    async post(line) {
      const reply = await requestMcp("POST", line);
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
      if (session) await requestMcp("DELETE").catch(() => {});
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

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    await relay(connection(process.env), process.stdin, process.stdout);
  } catch {
    console.error("Fingertip: check Tailscale and paired access. Run fingertip pair locally or check your manual token. Check the phone before repeating an action.");
    process.exitCode = 1;
  }
}
