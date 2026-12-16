import { runBridge } from "./bridge.ts";

// Pairing and unpairing stay outside the plugin. Keep the destination fixed
// even when the shell has configured a different URL for the standalone CLI.
await runBridge("http://127.0.0.1:8766/mcp", new Set([
  "phone_status", "phone_list_apps", "phone_ui_tree", "phone_screenshot",
  "phone_launch", "phone_tap", "phone_swipe", "phone_scroll", "phone_type", "phone_key",
]));
