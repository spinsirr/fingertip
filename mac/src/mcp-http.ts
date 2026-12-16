import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { WebStandardStreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js";
import type { PhoneServer } from "./server.ts";
import type { DeviceStore } from "./store.ts";
import { registerTools } from "./tools.ts";

export const MCP_PATH = "/mcp";
export const PAIR_PATH = "/pair";
const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]"]);

/** A request without Origin (a CLI agent) passes. A browser page on another site does not. */
function originAllowed(req: Request): boolean {
  const origin = req.headers.get("origin");
  if (origin === null) return true;
  try {
    return LOCAL_HOSTS.has(new URL(origin).hostname);
  } catch {
    return false;
  }
}

export type McpHttpOptions = {
  /** 0 picks a free port. */
  port: number;
  phone: PhoneServer;
  store: DeviceStore;
};

export type McpHttpServer = ReturnType<typeof startMcpHttp>;

/** Streamable HTTP MCP on 127.0.0.1. Each client gets its own session; all share one phone server. */
export function startMcpHttp(opts: McpHttpOptions) {
  const sessions = new Map<string, WebStandardStreamableHTTPServerTransport>();

  async function handle(req: Request): Promise<Response> {
    const path = new URL(req.url).pathname;
    if (path !== MCP_PATH && path !== PAIR_PATH) return new Response("not found", { status: 404 });
    if (!originAllowed(req)) return new Response("forbidden origin", { status: 403 });
    // Lets `fingertip setup` draw the pairing QR in the terminal. Same reach as the phone_pair tool.
    if (path === PAIR_PATH) {
      if (req.method !== "POST") return new Response("POST only", { status: 405 });
      try {
        return Response.json({ payload: await opts.phone.newPairingPayload() });
      } catch (e) {
        console.error("[fingertip] pairing failed", e instanceof Error ? e.message : e);
        return new Response("cannot verify tailnet", { status: 503 });
      }
    }

    const sessionId = req.headers.get("mcp-session-id");
    if (sessionId !== null) {
      const existing = sessions.get(sessionId);
      if (!existing) return new Response("unknown session", { status: 404 });
      return existing.handleRequest(req);
    }
    if (req.method !== "POST") return new Response("missing Mcp-Session-Id header", { status: 400 });

    const transport = new WebStandardStreamableHTTPServerTransport({
      sessionIdGenerator: () => crypto.randomUUID(),
      onsessioninitialized: (id) => {
        sessions.set(id, transport);
      },
    });
    transport.onclose = () => {
      if (transport.sessionId) sessions.delete(transport.sessionId);
    };
    const mcp = new McpServer({ name: "fingertip", version: "0.1.0" });
    const phone = opts.phone;
    const controller = crypto.randomUUID();
    const forClient: PhoneServer = {
      ...phone,
      command: (name, args, device, timeoutMs) =>
        phone.command(name, args, device, timeoutMs, mcp.server.getClientVersion()?.name, controller),
    };
    registerTools(mcp, forClient, opts.store);
    await mcp.connect(transport);
    return transport.handleRequest(req);
  }

  const server = Bun.serve({ hostname: "127.0.0.1", port: opts.port, idleTimeout: 0, fetch: handle });
  const port = server.port as number;

  return {
    port,
    url: `http://127.0.0.1:${port}${MCP_PATH}`,
    async stop(): Promise<void> {
      await Promise.all([...sessions.values()].map((t) => t.close()));
      await server.stop(true);
    },
  };
}
