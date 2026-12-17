# Fingertip CLI and MCP adapter

Android runs the tools. The CLI sends JSON-RPC to `/rpc` over Tailscale. The stdio adapter forwards MCP messages to `/mcp`, keeps the session ID in memory and closes the session on normal EOF. Both read the same connection settings. No Mac background service is needed.

## Mac menu bar

The optional Mac app uses Rust and AppKit. It shares the CLI pairing and reads the phone status on demand. Quit the app without interrupting MCP clients.

Use macOS 14.4 or later. Install Tailscale and Node.js 20.19 or later. The app checks `/opt/homebrew/bin/node` and `/usr/local/bin/node`.

1. To build from source, install Rust, the Apple command line tools and `rsvg-convert`.
2. Run `npm ci --prefix desktop` and `make -C desktop/mac app` from the repository root.
3. Open `desktop/mac/target/Fingertip.app`. The local build uses an ad hoc signature.
4. Select **Pair a Phone** from the menu bar. To enter an address, hold Option and select **Enter Phone Address**.
5. On Android, tap **Direct MCP → Pair a computer**. Enter the code only in the Mac pairing dialog.
6. Select **Check Connection**. Select the phone name for details. Restart your MCP client after pairing.

## Pair a computer with the CLI

Use Node.js 20.19+ on the computer. Connect both devices to the same trusted Tailscale network with MagicDNS. Follow the [Android setup guide](../README.md#get-started) and review app access before pairing.

From the repository root, install the dependencies once with `npm ci --prefix desktop`. To make the `fingertip` command available, optionally run `(cd desktop && npm link)`.

1. In Fingertip on Android, tap **Direct MCP → Pair a computer**. Keep the dialog visible.
2. Run `fingertip pair` in your own terminal. From source, `node desktop/plugin/cli.mjs pair` works without linking. From the extracted plugin ZIP, run `node cli.mjs pair` in the extracted folder. Dependencies are included in the ZIP.
3. Pick the phone matching the Tailscale address under **Show phone address**. The CLI filters the device list from `tailscale status --json` for online Android peers. This can include devices without Fingertip. Only the selected peer receives a pairing request. If the CLI or OS information is unavailable, enter the phone’s Tailscale IPv4 or displayed MCP URL manually.
4. Type the six digits at the hidden prompt. The code lasts two minutes and permits three attempts. Keep it out of chat, command arguments and logs.
5. For CLI-only use, run `fingertip status`. For a stdio MCP client use command `node` with one argument, the absolute path to `desktop/plugin/stdio.mjs` or the extracted `stdio.mjs`. The plugin already declares this in `mcp.json`. Remove **both** manual environment variables below. Run the client as the same OS user with Node.js and the discovery CLI available. Restart the client and check `phone_status`.

One phone is saved per desktop account. Pairing another replaces the local record. Revoke the old computer entry on the previous phone too. The adapter stores a private key in `~/.fingertip/paired-phone.json` with owner-only file permissions on POSIX. Keep it out of shared folders and backups. Anyone with that key and access from your computer’s Tailscale address can request new tokens while paired access is on.

Use **Stop paired access** to invalidate current tokens, **Start paired access** to resume, or **Revoke this computer** to remove trust. Restart the client after a stop. If the computer’s Tailscale IP changes, revoke the old entry and pair again. Check the phone before repeating any action after a connection failure.

## Direct CLI calls

After pairing you can talk to the phone without running an AI client. Use the linked command below, or substitute `node desktop/plugin/cli.mjs` from source or `node cli.mjs` inside the extracted ZIP.

```sh
fingertip status
fingertip tools
fingertip apps
fingertip tree --bounds
fingertip release
```

A tree shows the latest node IDs. For example, if node 12 is the intended control in your test app, run `fingertip tap --id 12` before releasing control. You can also use `fingertip tap --text "Settings"`, `fingertip scroll down`, `fingertip back` and `fingertip home`. The phone checks app grants, screen changes, lock state and approvals on both routes.

All CLI processes using the same computer pairing share the latest tree. Work through one sequence at a time. Control expires after 30 seconds of inactivity. `fingertip release` gives it up early, so an MCP session can take over. Read the tree again after a change, timeout or handoff.

For any method in `fingertip tools`, pass one JSON object or use `-` for stdin.

```sh
fingertip call ui_tree '{"bounds":true}'
printf '%s' '{"bounds":true}' | fingertip call ui_tree -
```

CLI 0.4 needs Fingertip 1.2+ on Android. The previous `call phone_ui_tree` syntax still works. Commands print the native JSON result (for example, `{"tree":"..."}`) or JSON-RPC error on stdout. Scripts that used MCP content blocks should read these fields directly. Exit status 1 indicates failure or denial and 2 indicates invalid CLI syntax. Keep screen data out of logs and secrets out of command history. Check the phone before retrying a failed action.

Use `fingertip mcp` to launch the stdio adapter for an MCP client. The adapter keeps each MCP session separate from the CLI.

## Manual access

For native Streamable HTTP clients, choose **Manual access for one hour** on Android, enter the computer’s Tailscale IPv4, then use the exact URL and bearer token under **Show connection details**. This mode works without pairing. For a one-hour grant through stdio, set both variables privately in the client process environment. They override saved pairing.

| Variable | Value |
| --- | --- |
| `FINGERTIP_PHONE_IP` | The phone’s Tailscale IPv4, without a scheme, path or port |
| `FINGERTIP_TOKEN` | The current 32-character token, without the Bearer prefix |

Never put a token into a shared manifest, chat or repository. Restart the adapter with a new token after each manual grant.

## Desktop plugin

Run `npm ci --prefix desktop` followed by `python3 desktop/build.py` from the repository root to produce `desktop/dist/fingertip.zip`. See the [local plugin guide](https://developers.openai.com/plugins/build/plugins) for testing with a compatible host. Installation in ChatGPT and directory approval are unverified.

## Upgrading

1. Stop any foreground `fingertip serve` process. If you installed the old launch agent and still have its source, run `bun run src/index.ts uninstall-service` from its old `mac/` directory. Otherwise unload `dev.fingertip.server` with `launchctl bootout "gui/$(id -u)/dev.fingertip.server"` and move its plist out of `~/Library/LaunchAgents/`. Updating Android cannot stop software on your computer.
2. Remove old Fingertip entries pointing to localhost or the Bun CLI and disable the previous plugin. Retire any old pairing credentials, QR images and logs in `~/.fingertip` when you no longer need them.
3. Review Android app grants. Pair again or enable manual access. Configure the client with the new phone endpoint or stdio adapter and check `phone_status`.
