# Desktop adapter

Use a native Streamable HTTP client when possible. Configure the exact numeric URL and bearer token shown in **Settings → Direct MCP → Show connection details** on Android. See the [phone setup guide](../README.md#get-started).

## For stdio clients

The adapter forwards JSON-RPC messages to the phone, keeps the MCP session ID in memory and closes the session on normal EOF. Android provides all tool definitions. No daemon, package manager or background installation is needed.

Use Node.js 20+ and run `node /absolute/path/to/desktop/plugin/stdio.mjs`. Configure these variables privately in the client process environment.

| Variable | Value |
| --- | --- |
| `FINGERTIP_PHONE_IP` | The phone’s Tailscale IPv4, without a scheme, path or port |
| `FINGERTIP_TOKEN` | The current 32-character token, without the Bearer prefix |

The host must pass both variables to its stdio child. If it strips custom variables, use a client with direct HTTP support. Never put a token into a shared manifest, chat or repository. Restart the adapter with a new token after each grant. Only use it while connected to your trusted Tailscale network.

## Desktop plugin

Run `python3 desktop/build.py` from the repository root to produce `desktop/dist/fingertip.zip`. Use the [local plugin guide](https://developers.openai.com/plugins/build/plugins) for testing with a compatible host. The plugin has no embedded credentials. Make Node.js available on the host’s PATH and configure the variables above. Installation in ChatGPT and directory approval are unverified.

## Upgrading

1. Stop any foreground `fingertip serve` process. If you installed the old launch agent and still have its source, run `bun run src/index.ts uninstall-service` from its old `mac/` directory. Otherwise unload `dev.fingertip.server` with `launchctl bootout "gui/$(id -u)/dev.fingertip.server"` and move its plist out of `~/Library/LaunchAgents/`. Updating Android cannot stop software on your computer.
2. Remove old Fingertip entries pointing to localhost or the Bun CLI and disable the previous plugin. Retire any old pairing credentials, QR images and logs in `~/.fingertip` when you no longer need them.
3. Review Android app grants. Enable Direct MCP for the computer’s Tailscale IP. Configure the client with the new phone endpoint or stdio adapter and check `phone_status`.
