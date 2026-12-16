import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";

/** The next step for the agent, by failure code. PROTOCOL.md lists the codes. */
const NEXT = {
  locked: "Ask the user to unlock it, then retry.",
  sensitive: "Stop. Leave this step to the owner. Do not request secrets or try another tool.",
  declined: "Stop. Do not retry or attempt this action another way.",
  paused: "Stop and tell the user. They can resume control in the Fingertip app.",
  busy: "Stop. Wait for the other agent to release the phone before you try again. Do not retry automatically.",
  blocked_app: "Press home, or ask the user to do this step.",
  stale_node: "Read the tree again with phone_ui_tree and use a new id.",
  no_match: "Read the tree and tap by id, or by x and y.",
  ambiguous: "Tap one of these by id:",
  no_window: "Wait a moment and call phone_ui_tree again. If it stays empty, ask the user to check the phone.",
  not_installed: "Check the package name with phone_list_apps.",
  launch_blocked:
    "Ask the user to open the allowed app on their phone.",
  not_scrollable: "Pass the id of a node with the scroll flag, or use phone_swipe.",
  not_editable: "Tap the text field first, or pass nodeId of a node with the edit flag.",
  secure_window: "Use phone_ui_tree to read this screen.",
  action_failed: "Read the tree, then try another target or another way (id, text, or x and y).",
  bad_args: "Fix the arguments as the tool description says.",
  unsupported: "Ask the user to update the Fingertip app on the phone.",
  internal: "Tell the user: this is a bug in Fingertip.",
  no_phone: "Call phone_status. Ask the owner to pair a new phone locally on the Mac or open Fingertip on a paired phone.",
  disconnected: "The action may have run. Call phone_status, then read the screen when the phone is back.",
  timeout: "The action may have run. Check the result with the owner before repeating it.",
} as const;

export type ErrorCode = keyof typeof NEXT;

const isCode = (code: string): code is ErrorCode => Object.hasOwn(NEXT, code);

export class PhoneError extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

/**
 * `code: message next-step`. A message can carry more lines (the candidates of `ambiguous`):
 * they go after the next step. An unknown code from a newer phone app gets no next step.
 */
export function errorText(code: string, message: string): string {
  const [first = "", ...rest] = message.split("\n");
  const next = isCode(code) ? ` ${NEXT[code]}` : "";
  return [`${code}: ${first}${next}`, ...rest].join("\n");
}

export function toolError(e: unknown): CallToolResult {
  const t =
    e instanceof PhoneError
      ? errorText(e.code, e.message)
      : errorText("internal", e instanceof Error ? e.message : String(e));
  return { isError: true, content: [{ type: "text", text: t }] };
}
