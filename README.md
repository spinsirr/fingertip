<div align="center">
  <img src="mac/plugin/assets/icon.svg" width="84" height="84" alt="">
  <h1>Fingertip</h1>
  <p><strong>Use your Android phone from an AI assistant on your Mac.</strong></p>
  <p>Android 11+ · macOS · MCP · MIT</p>
  <p><a href="README.zh-CN.md">简体中文</a> · <a href="#get-started">Get started</a> · <a href="PRIVACY.md">Privacy</a> · <a href="TERMS.md">Terms</a></p>
</div>

> “Open my test app, scroll to the bottom of the settings page and tell me which options are disabled. Leave the settings unchanged.”

Fingertip lets an MCP client read and interact with real Android apps. You choose the apps on your phone. The assistant can open them, read visible labels, tap controls, scroll and enter text. No USB debugging is required.

**Available from source.** Setup can connect Claude Code, Codex and Cursor. The [desktop plugin](mac/README.md#desktop-plugin) is a local test build. It has not been published in the OpenAI Plugin Directory.

## What the phone shares

| On your phone | What the assistant can do |
| --- | --- |
| Unlocked, app allowed | Read the app’s screen and act on it. Recognized actions such as sending or deleting require confirmation on the phone. |
| Unlocked, app blocked | See that access is blocked. The app’s content stays hidden. |
| Locked | Read time, available battery level and display metadata. You can opt in to visible notification previews from allowed apps. Controls and screenshots are disabled. |
| Screenshot requested | Review each image before sharing it on Android 14+. Screens with editable fields are excluded. |

App access starts off. Grants apply to all paired computers. Filters can miss sensitive content, so keep sensitive apps off. Your assistant may send screen text and approved images to its AI provider. See [what is stored and how to remove it](PRIVACY.md).

## Get started

You need a Mac with [Bun](https://bun.sh/) 1.2+, JDK 21 and Android SDK Platform 37, plus an Android 11+ phone. Connect both devices to the same [Tailscale](https://tailscale.com/) network with MagicDNS enabled.

### 1. Build the app and start setup on your Mac

```sh
git clone https://github.com/spinsirr/fingertip.git
cd fingertip
(cd android && ./gradlew :app:assembleDebug)
cd mac
bun install --frozen-lockfile
bun run src/index.ts setup
```

Setup installs a background service on the Mac. The APK uses a development signing key, including for release builds. If Android reports a signature mismatch, check the existing installation before replacing it. Uninstalling deletes app data.

### 2. Pair on the phone

1. Scan the first QR code with the phone camera to download the APK you just built.
2. Install Fingertip, review the privacy notice and enable its Android Accessibility service.
3. Scan the second code **inside Fingertip** to pair. Keep both codes out of chat.
4. In **App access**, enable one non-sensitive test app. At the terminal, choose which clients to connect.

### 3. Try a read-only task

With the phone unlocked, ask your assistant:

> Which apps have I shared with Fingertip? Don’t open any of them.

If the list is empty, check **App access**. If the phone is missing, run `bun run src/index.ts doctor` from `mac/`. To stop, pause in Fingertip. Pause resets when the app process restarts. Turn off its Accessibility service for a lasting stop.

## How it connects

```text
Mac     MCP client or desktop plugin
                     │  localhost · 127.0.0.1:8766/mcp
        Fingertip MCP service
                     ▲  private WebSocket · Tailscale · port 8765
Android Fingertip app and Accessibility service
```

The phone initiates the connection to the Mac. Fingertip runs no hosted relay or AI model. A Mac can pair with several phones, and each phone accepts one controller at a time.

[Client setup and troubleshooting](mac/README.md) · [Wire protocol](PROTOCOL.md) · [MIT license](LICENSE)

## Development

Run from the repository root.

```sh
(cd mac && bun install --frozen-lockfile && bun test && bun run typecheck)
(cd android && ./gradlew testDebugUnitTest assembleDebug)
```

For help, [open an issue](https://github.com/spinsirr/fingertip/issues). Keep pairing codes, screenshots, logs and personal device data out of public reports.
