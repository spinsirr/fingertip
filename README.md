<div align="center">
  <img src="desktop/plugin/assets/icon.svg" width="84" height="84" alt="">
  <h1>Fingertip</h1>
  <p><strong>Use your Android phone from a desktop AI assistant.</strong></p>
  <p>Android 11+ · Tailscale · MCP · MIT</p>
  <p><a href="README.zh-CN.md">简体中文</a> · <a href="#get-started">Get started</a> · <a href="PRIVACY.md">Privacy</a> · <a href="TERMS.md">Terms</a></p>
</div>

> “Open my test app, scroll to the bottom of the settings page and tell me which options are disabled. Leave the settings unchanged.”

Fingertip lets an MCP client read and interact with real Android apps. You choose the apps on your phone. The assistant can open them, read visible labels, tap controls, scroll and enter text. No USB debugging is required.

**Android hosts the MCP server.** A desktop client can connect over Tailscale using Streamable HTTP. For clients that require stdio, an [optional desktop adapter](desktop/README.md) forwards the same requests. No Mac background service is required. This beta is available from source and has not been published in the OpenAI Plugin Directory.

## What the phone shares

| On your phone | What the assistant can do |
| --- | --- |
| Unlocked, app allowed | Read the app’s screen and act on it. Recognized actions such as sending or deleting require confirmation on the phone. |
| Unlocked, app blocked | See that access is blocked. The app’s content stays hidden. |
| Locked | Read time, available battery level and display metadata. You can opt in to visible notification previews from allowed apps. Controls and screenshots are disabled. |
| Screenshot requested | Review each image before sharing it on Android 14+. Screens with editable fields are excluded. |

App access starts off. Each new connection inherits your existing app choices. Filters can miss sensitive content, so keep sensitive apps off. Your assistant may send screen text and approved images to its AI provider. See [what is stored and how to remove it](PRIVACY.md).

## Get started

You need an Android 11+ test phone, a trusted computer and Tailscale on both devices. For a source build, install JDK 21 and Android SDK Platform 37.

### 1. Build and install

```sh
git clone https://github.com/spinsirr/fingertip.git
cd fingertip/android
./gradlew :app:assembleDebug
```

Transfer `app/build/outputs/apk/debug/app-debug.apk` to your phone and install it. The project uses a development signing key, including for release builds. Check any signature mismatch carefully. Uninstalling deletes app data.

### 2. Authorize one computer

1. Join the same Tailscale network and enable MagicDNS.
2. Review the privacy notice, then enable Fingertip in Android Accessibility. In **⋮ → App access**, choose a non-sensitive test app.
3. Select **Direct MCP → Set up direct access** and enter the **computer’s** Tailscale IPv4. Enable access for one hour.
4. On the phone, open **Settings → Direct MCP → Show connection details**. In the desktop client, enter the **phone’s** displayed URL and bearer token. Keep the token out of chat, logs and version control.

### 3. Try a read-only task

Start with `phone_status`. Unlock your phone and ask your assistant:

> Which apps have I shared with Fingertip? Don’t open any of them.

Pause blocks screen reads and actions. **Stop and revoke token** ends access. The service also forgets the token when Accessibility stops. A new grant requires a new token.

## Upgrading from the Mac service

The old localhost address, pairing codes and desktop ZIP are incompatible with this build. [Retire the old service and update your client](desktop/README.md#upgrading). Check your existing app grants before enabling Direct MCP. Android sleep and VPN routing may affect connectivity. Physical device testing is still needed.

## Development

From the repository root, run the Android tests and build. The optional adapter uses Node.js 20+ and Python 3 for packaging.

```sh
(cd android && ./gradlew testDebugUnitTest assembleDebug)
node --test desktop/stdio.test.mjs
python3 desktop/build.py
```

[Protocol and limits](PROTOCOL.md) · [MIT license](LICENSE) · [Report a problem](https://github.com/spinsirr/fingertip/issues)

Keep tokens, screenshots, logs and personal device data out of public reports.
