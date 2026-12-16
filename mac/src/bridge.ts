import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { Server } from "@modelcontextprotocol/sdk/server/index.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import {
  CallToolRequestSchema,
  CallToolResultSchema,
  ListToolsRequestSchema,
} from "@modelcontextprotocol/sdk/types.js";

/** Stdio MCP server that forwards tools/list and tools/call to the running service. Exits if the service is down. */
export async function runBridge(url: string, allowedTools?: ReadonlySet<string>): Promise<void> {
  const server = new Server(
    { name: "fingertip", version: "0.1.0" },
    { capabilities: { tools: {} } },
  );

  let closing = false;
  // The service names the agent on the phone by the MCP client name, so the bridge connects with the
  // agent's own name, which it knows only after initialize. Agents list tools right after it.
  let upstream: Promise<Client> | null = null;
  const connected = (): Promise<Client> => {
    upstream ??= (async () => {
      const agent = server.getClientVersion();
      if (!agent) throw new Error("the agent sent a request before initialize");
      const client = new Client({ name: agent.name, version: agent.version });
      try {
        await client.connect(new StreamableHTTPClientTransport(new URL(url)));
      } catch (e) {
        console.error(
          `fingertip: cannot reach the service at ${url} (${e instanceof Error ? e.message : e}). Start it with \`fingertip serve\`, or install it with \`fingertip install-service\`.`,
        );
        process.exit(1);
      }
      client.onclose = () => {
        if (closing) return;
        console.error("fingertip: the service closed the connection");
        process.exit(1);
      };
      return client;
    })();
    return upstream;
  };

  server.setRequestHandler(ListToolsRequestSchema, async () => {
    const result = await (await connected()).listTools();
    if (!allowedTools) return result;
    return { ...result, tools: result.tools.filter(tool => allowedTools.has(tool.name)) };
  });
  server.setRequestHandler(CallToolRequestSchema, async (req) => {
    // Hiding a tool from discovery alone would still allow a direct tools/call.
    if (allowedTools && !allowedTools.has(req.params.name)) {
      return { isError: true, content: [{ type: "text", text: "Tool unavailable in the desktop plugin." }] };
    }
    return (await connected()).callTool(req.params, CallToolResultSchema);
  });

  const shutdown = (): void => {
    closing = true;
    const done = upstream === null ? Promise.resolve() : upstream.then((c) => c.close());
    void done.finally(() => process.exit(0));
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
  process.stdin.on("end", shutdown);

  await server.connect(new StdioServerTransport());
}
