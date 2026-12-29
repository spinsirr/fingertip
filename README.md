<div align="center">
  <img src="desktop/plugin/assets/icon.svg" width="84" height="84" alt="">
  <h1>Fingertip</h1>
  <p><strong>Use your Android phone from a desktop AI assistant.</strong></p>
  <p>Android 11+ · Tailscale · MCP · MIT</p>
  <p><a href="README.zh-CN.md">简体中文</a> · <a href="#get-started">Get started</a> · <a href="PRIVACY.md">Privacy</a> · <a href="TERMS.md">Terms</a></p>
</div>

> “Open my test app, scroll to the bottom of the settings page and tell me which options are disabled. Leave the settings unchanged.”

Fingertip lets an MCP client read and interact with real Android apps. You can block individual apps on your phone. The assistant can open allowed apps, read visible labels, tap controls, scroll and enter text. No USB debugging is required.

**Android hosts the tools.** The CLI calls `/rpc` over Tailscale. MCP clients use the same tools through the Streamable HTTP adapter at `/mcp`. Both paths share phone permissions and authentication. For clients that require stdio, an [optional desktop adapter](desktop/README.md) forwards the same requests. No Mac background service is required. This beta is available from source and has not been published in the OpenAI Plugin Directory.

## What the phone shares

| On your phone | What the assistant can do |
| --- | --- |
| Unlocked, app allowed | Read the app’s screen and act on it. Recognized actions such as sending or deleting require confirmation on the phone. |
| Unlocked, app blocked | See that access is blocked. The app’s content stays hidden. |
| Locked | Read time, available battery level and display metadata. You can opt in to visible notification previews from allowed apps. Controls and screenshots are disabled. |
| Screenshot requested | On Android 14+, preview the first screenshot and allow screenshots for this session. Later screenshots of allowed apps need no further approval. Fingertip blocks screenshots of sensitive screens. |

On your phone, Fingertip covers editable fields, including empty fields, with solid black rectangles. It does this before it shows the preview, resizes the screenshot or sends it. Other parts of the screenshot may show private information.

Fingertip allows access to all ordinary apps by default, including apps you install later. This includes ordinary screens in Fingertip and Android Settings. Protected apps and apps you already blocked stay blocked. Each new connection uses the same settings. Filters can miss sensitive content, so keep sensitive apps off. Your assistant may send screen text and screenshots to its AI provider. See [what is stored and how to remove it](PRIVACY.md).

## Get started

You need an Android 11+ test phone, a trusted computer and Tailscale on both devices. For a source build, install JDK 21 and Android SDK Platform 37.

### 1. Build and install

```sh
git clone https://github.com/spinsirr/fingertip.git
cd fingertip/android
./gradlew :app:assembleDebug
```

Transfer `app/build/outputs/apk/debug/app-debug.apk` to your phone and install it. The project uses a development signing key, including for release builds. Check any signature mismatch carefully. Uninstalling deletes app data.

### 2. Pair a computer

1. Join the same Tailscale network and enable MagicDNS. Install Node.js 20.19+ and the Tailscale CLI on the computer.
2. Enable Fingertip in Android Accessibility. Before connecting, open **⋮ → App access** and turn off access to any apps you want to keep private.
3. Run `npm ci --prefix desktop` once from the repository root. On the phone, tap **Direct MCP → Pair a computer** and keep the dialog open.
4. In your own terminal, run `node desktop/plugin/cli.mjs pair` or `fingertip pair` if installed. Select the Android device (tap **Show phone address** to check the address) and type the six digits. The code lasts two minutes and allows three attempts. Never send it in chat.
5. Skip this step for CLI-only use. Configure your stdio MCP client with command `node` and a single argument, the absolute path to `desktop/plugin/stdio.mjs`. The plugin includes this configuration. Restart the client.

Discovery lists online Android devices reported by Tailscale. You can enter the phone address manually if it is missing. For native HTTP clients, use [one-hour manual access](desktop/README.md#manual-access).

### 3. Try a read-only task

After pairing, you can [call the phone directly](desktop/README.md#direct-cli-calls) over JSON-RPC. CLI 0.4 requires Fingertip 1.2 or later on Android.

```sh
node desktop/plugin/cli.mjs tools
node desktop/plugin/cli.mjs status
node desktop/plugin/cli.mjs tree
node desktop/plugin/cli.mjs release
```

With the installed CLI, use `fingertip tree` to read the screen. Run `fingertip release` or wait 30 seconds before switching to MCP. Unlock your phone and ask your assistant

> Which apps have I shared with Fingertip? Don’t open any of them.

Pause blocks screen reads and actions. Paired computers automatically renew one-hour tokens while access is on. **Stop paired access** invalidates tokens and keeps the pairing. Tap **Start paired access** and restart the client to resume. **Revoke this computer** removes trust for one computer.

If the network drops during paired access, leave Fingertip in the background. Access resumes when the same Tailscale network and phone address return. You can still tap **Stop paired access** while Fingertip waits. One-hour manual access does not restart automatically.

## Upgrading from the Mac service

The old localhost address, pairing codes and desktop ZIP are incompatible with this build. [Retire the old service and update your client](desktop/README.md#upgrading). Check your existing app grants before enabling Direct MCP. Android sleep and VPN routing may affect connectivity. Physical device testing is still needed.

## Development

From the repository root, run the Android tests and build. The optional adapter uses Node.js 20.19+ and Python 3 for packaging.

```sh
(cd android && ./gradlew testDebugUnitTest assembleDebug)
npm ci --prefix desktop
node --test desktop/*.test.mjs
python3 desktop/build.py
```

[Protocol and limits](PROTOCOL.md) · [MIT license](LICENSE) · [Report a problem](https://github.com/spinsirr/fingertip/issues)

Keep pairing codes, private keys, tokens, screenshots, logs and personal device data out of public reports.
