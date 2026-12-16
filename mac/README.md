# Fingertip: Mac side

One always-on process. It runs two servers:

- The phone WebSocket server listens on the Tailscale IPv4 address at port 8765, path `/ws`. See `../PROTOCOL.md`.
- An MCP server over Streamable HTTP, on `127.0.0.1:8766`, path `/mcp`. Many agents can connect. One agent at a time controls each phone.

An agent keeps control while its commands run and for 30 seconds after its last command completes.
If the user pauses control or the phone disconnects, control ends when outstanding commands finish.
Other agents get `busy` if they try to control the phone. They can still call `phone_status`.

If Tailscale is down or a port is busy, `serve` exits with an error on stderr.

Use the same tailnet on each phone and computer. Enable MagicDNS.
Fingertip checks the device address and tailnet with `tailscale status --json`.
It rejects shared devices and addresses that only appear in subnet routes.
Restart Fingertip if you switch tailnets or change the computer's Tailscale name or address.
The MCP server refuses a request with an `Origin` header that is not localhost.

## Quick start

Build the Android app first: `cd android && ./gradlew :app:assembleDebug`. Then:

```sh
cd mac
bun install
bun run src/index.ts setup        # --apk <path> uses another APK file
```

`setup` checks Bun and Tailscale, installs the launchd service, and shows a QR code for the APK. The service serves it at `http://<tailscale-ip>:8765/fingertip.apk` (no other file). Then it shows the pairing QR code and waits for the phone. At the end it offers to add Fingertip to Claude Code, Codex and Cursor. It asks before each change and never changes an entry that exists. On a system other than macOS, run `serve` yourself with `FINGERTIP_APK=<path>`.

`bun run src/index.ts doctor` runs the same checks and changes nothing.

How `setup` adds Fingertip:

- Claude Code: `claude mcp add --transport http -s user fingertip http://127.0.0.1:8766/mcp`.
- Codex: it appends `[mcp_servers.fingertip]` with `url` to `~/.codex/config.toml`.
- Cursor: it adds a stdio entry (`fingertip mcp`) to `~/.cursor/mcp.json`.

## Desktop plugin

This is a source build for local testing with the ChatGPT desktop app. Complete [phone setup](../README.md#get-started) first. Skip direct client registration if you only want the plugin. Pair in the terminal so no pairing QR code enters the conversation.

The ZIP contains a stdio bridge with its JavaScript dependencies, an onboarding skill and the plugin manifest. It requires Bun on the desktop app's PATH and the Mac service on `127.0.0.1:8766`. It includes neither the Android app nor a copy of your device records. The plugin exposes ten phone tools. Pairing and unpairing remain separate from the plugin.

From `mac/`, use Bun 1.4.5 or later and the system `zip` and `unzip` commands.

```sh
bun install --frozen-lockfile
bun run build:plugin
unzip -l dist/fingertip.zip
```

To try the plugin locally, extract the ZIP into a fresh `plugins/fingertip/` folder in a local marketplace. Use the [local installation guide](https://developers.openai.com/plugins/build/plugins) to add that folder to the marketplace. Restart the desktop app, install Fingertip from that source and start a local thread. Check the phone connection first, then try listing allowed apps on an unlocked phone.

For an isolated smoke test, use a development machine with port 8766 free. Run `bun run scripts/check-plugin.ts` after building. The check unpacks the archive in a temporary directory and starts a loopback service with an empty device store. It checks tool discovery, blocked calls and the disconnected state. It cannot test Android permissions or installation in ChatGPT.

## Run the service

```sh
bun install
bun run src/index.ts serve
```

To start it at login and keep it running, use launchd:

```sh
bun run src/index.ts install-service     # writes ~/Library/LaunchAgents/dev.fingertip.server.plist and loads it
bun run src/index.ts uninstall-service   # reverses it
```

The log is `~/.fingertip/server.log`.

## Connect an agent

Call `phone_pair` and scan the QR code in Fingertip. Get a new code for each phone.
To add another Mac, request a code on that Mac. On the phone, select **Settings → Pair another computer**.
Each phone accepts one agent at a time across all paired Macs. Pause stops control from all Macs.
Update each Mac before you update Android. The phone verifies each Mac on reconnect.

Claude Code:

```sh
claude mcp add --transport http -s user fingertip http://127.0.0.1:8766/mcp
```

Codex (`~/.codex/config.toml`, or `codex mcp add fingertip --url http://127.0.0.1:8766/mcp`):

```toml
[mcp_servers.fingertip]
url = "http://127.0.0.1:8766/mcp"
```

Cursor: the format for HTTP servers is not confirmed here. Use the stdio bridge in `~/.cursor/mcp.json`:

```json
{
  "mcpServers": {
    "fingertip": {
      "command": "bun",
      "args": ["run", "/absolute/path/to/fingertip/mac/src/index.ts", "mcp"]
    }
  }
}
```

The bridge (`fingertip mcp`) is a stdio MCP server. It forwards to the running service. It works for any agent that does not support HTTP MCP. If the service is not running, it exits with an error.

## App access

On the phone, open **App access** and turn on each app you want to share. Upgrades start with no grants. Only allowed apps appear in `phone_list_apps`. The separate lock screen notification switch starts off. Locked phones offer a read-only summary in `phone_ui_tree`. Review [Privacy](../PRIVACY.md) before connecting an agent.

## Tools

`phone_pair`, `phone_status`, `phone_unpair`, `phone_ui_tree`, `phone_screenshot`, `phone_tap`, `phone_swipe`, `phone_scroll`, `phone_type`, `phone_key`, `phone_launch`, `phone_list_apps`.

The actions (`phone_tap`, `phone_swipe`, `phone_scroll`, `phone_type`, `phone_key`, `phone_launch`) wait until the screen settles and return the new screen as text.

## Files and settings

- Devices: `~/.fingertip/devices.json` (mode 0600, directory 0700).
- QR code: `~/.fingertip/pair.png`.
- `TAILSCALE_BIN`: path of the Tailscale CLI (default: `tailscale` on PATH, then the Tailscale app, then `/usr/local/bin/tailscale`).
- `FINGERTIP_APK`: the APK that `serve` offers at `/fingertip.apk` (default: the Android debug build in this repo).
- `FINGERTIP_PORT` (default 8765) and `FINGERTIP_MCP_PORT` (default 8766): ports of `serve`. `fingertip mcp` reads the second one too. `FINGERTIP_MCP_URL` overrides the full bridge URL.

## Develop

```sh
bun test
bunx tsc --noEmit
```
