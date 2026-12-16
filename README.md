# Fingertip

Use an MCP client on your Mac to read and operate selected apps on your Android phone. For example, ask your agent to open a test app, navigate to a screen and report which controls are visible.

[Privacy policy](PRIVACY.md) · [Mac setup](mac/README.md) · [Protocol](PROTOCOL.md) · [MIT license](LICENSE)

```text
MCP client on your Mac
      │  localhost
Fingertip Mac service
      │  Tailscale
Android app with Accessibility enabled
```

Fingertip runs no AI model or hosted relay. Your agent may send screen text and approved screenshots to its AI provider. Only connect trusted clients and devices.

## Get started

You need macOS, Bun 1.2 or later, JDK 21, Android SDK Platform 37 and an Android 11 or newer phone. Connect both devices to the same Tailscale network with MagicDNS enabled. The phone does not need USB debugging.

From the repository root, build your own test APK and start setup.

```sh
(cd android && ./gradlew :app:assembleDebug)
cd mac
bun install --frozen-lockfile
bun run src/index.ts setup
```

1. Follow the terminal prompts to install the Mac service and download the APK on the phone.
2. Review the privacy notice and enable Fingertip in Android Accessibility. Scan the pairing code with Fingertip. Keep both QR codes private.
3. Open **App access** on the phone and enable a test app. All apps start off. Grants apply to all paired computers.
4. Connect your MCP client using [the setup guide](mac/README.md). Try `phone_status` first, then `phone_list_apps` to check your grants.

## Limits and controls

- **Locked phone** — the text summary shows time and available battery level. Visible notification previews are optional. Device control and screenshots are blocked.
- **Unlocked phone** — recognized sensitive screens are blocked. Some actions, including recognized send, delete and submit controls, need approval on the phone. Filters can miss content. Keep sensitive apps off.
- **Screenshots** — Android 14 or later. Review the image before sharing. Screens with editable fields are excluded.
- **Stop access** — pause in Fingertip or disable its Accessibility service. Pause resets when the app process restarts.

This is a source build. The Android project currently uses a development signing key, including for its release build. A key mismatch prevents an in-place update. Do not uninstall an existing installation just to bypass a signature mismatch.

## Development

```sh
(cd mac && bun install --frozen-lockfile && bun test && bunx tsc --noEmit)
(cd android && ./gradlew testDebugUnitTest assembleDebug)
```

Keep pairing codes, logs, screenshots and personal device data out of public issues. See the [privacy policy](PRIVACY.md) for data sharing and retention.
