import { exchange } from "./transport.mjs";

// Aliases only. The phone advertises and validates the actual methods.
export function commandFor(command, params) {
  const [first, second] = params;
  if (!params.length) {
    if (["tools", "status", "release"].includes(command)) return { method: command };
    if (command === "apps") return { method: "list_apps" };
    if (command === "back" || command === "home") return { method: "key", args: { key: command } };
  }
  if (command === "tree" && (!params.length || (params.length === 1 && first === "--bounds"))) {
    return { method: "ui_tree", args: first ? { bounds: true } : {} };
  }
  if (command === "tap" && params.length === 2) {
    if (first === "--id" && /^\d+$/.test(second) && Number.isSafeInteger(Number(second))) {
      return { method: "tap", args: { id: Number(second) } };
    }
    if (first === "--text" && second) return { method: "tap", args: { text: second } };
  }
  if (command === "scroll" && params.length === 1) return { method: "scroll", args: { direction: first } };
  if (command === "call" && first && params.length <= 2) {
    const method = first.replace(/^phone_/, "");
    if (method) return { method };
  }
  throw new Error("Invalid command");
}

// A CLI process acquires its own ticket. The phone retires it after the one RPC request.
export async function invoke({ ip, token, accessToken }, method, params = {}, transport) {
  const body = JSON.stringify({ jsonrpc: "2.0", id: 1, method, params });
  if (Buffer.byteLength(body) > 65536) throw new Error("Request too large");
  const headers = {};
  if (accessToken) {
    token = await accessToken();
    headers["Fingertip-Retire-Token"] = "1";
  }
  const reply = await exchange(ip, token, "/rpc", "POST", body, headers, transport);
  if (reply.status === 404) throw new Error("Phone RPC unavailable", { cause: "rpc-unavailable" });
  if (reply.status !== 200) throw new Error("RPC connection rejected");
  const message = JSON.parse(reply.text);
  if (message?.jsonrpc !== "2.0" || message.id !== 1 ||
      Object.hasOwn(message, "result") === Object.hasOwn(message, "error") ||
      ("error" in message && !Number.isInteger(message.error?.code))) throw new Error("Invalid RPC response");
  return message;
}
