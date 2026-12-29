# Fingertip privacy notice

Fingertip lets an AI agent on an authorized computer read and use apps on your Android phone. Fingertip allows access to all ordinary apps by default, including apps you install later. This includes ordinary screens in Fingertip and Android Settings. Protected apps and apps you already blocked stay blocked. Before connecting, open **App access** and turn off access to apps you want to keep private. Keep work data, health information, identity documents, passwords, verification codes and payments private. Filters can miss content.

## What your agent can see and do

| Your choice | What an authorized computer can request |
| --- | --- |
| Accessibility on, phone locked | Time, battery level when available, screen dimensions, rotation and lock state |
| Lock screen notifications on | Also visible notification previews that Fingertip can match to allowed apps |
| An allowed app | Its name, screen text, controls and positions. The agent can open it, tap, scroll and enter text while unlocked. |
| Allow screenshots for this session | Screenshots of the active window of any allowed app on Android 14 or later. Fingertip blocks screenshots of sensitive screens. |
| Pause or turn off Accessibility | No new screen reads or actions. An authorized computer may still have device and connection information. |

On your phone, Fingertip covers editable fields, including empty fields, with solid black rectangles. It does this before it shows the preview, resizes the screenshot or sends it. Other parts of the screenshot may show private information.

Review the first screenshot on your phone. If you approve, the same client can request later screenshots without another prompt. Approval ends when you pause control, stop access, switch controllers or end the session.

Each client you authorize uses the same app settings. Fingertip blocks system controls, Android permission dialogs and some banking and payment apps. It allows WeChat, Alipay and Google Wallet unless you block them in **App access**. Fingertip checks for sensitive fields and text in all allowed apps. It omits editable values and stops when it detects a sensitive screen.

Fingertip uses Android Accessibility for screen content and actions. Routine swipes and taps can run without a prompt. Fingertip asks for approval on your phone when it recognizes actions such as sending, deleting or submitting. Only approve actions you understand. An app can give a control a misleading label or change what it does.

## Where data goes

Fingertip connects the phone and computer through your Tailscale network. Fingertip operates no cloud relay or model. Tailscale handles network connectivity under its own terms. Fingertip checks the active VPN, IP addresses, Tailscale DNS settings and a temporary bearer token. It trusts your VPN and the computer you select.

The CLI and MCP clients on the authorized computer can request results. CLI output may remain in your terminal history. An agent may send results, including screen text and screenshots, to its AI provider. Keep the bearer token out of chat. Check your agent and provider settings for storage and deletion. Actions such as sending a message can share data with the destination app and its recipients.

Direct MCP starts off. Enabling it permits both direct JSON-RPC and MCP calls under the same access rules. The desktop pairing command reads the Tailscale device list locally to show online Android devices. Only the device you select receives a pairing request, which includes your computer name and public key. You may also enter the phone address manually. During the two-minute pairing window, reachable peers on your Tailscale network can attempt pairing. Keep the six-digit code private and type it only in your terminal.

Paired computers can renew one-hour tokens while paired access is on. Anyone with the private key and access from the paired computer address can do this. In manual mode, the phone accepts a one-hour token from the one computer address you enter. Anyone on that computer with the token can use your grants. The phone keeps tokens in memory. Pausing blocks screen reads and actions. Stopping access invalidates tokens and leaves app grants, pairing records and activity in place.

## What stays on your devices

| Location | Data and retention |
| --- | --- |
| Phone | App access settings and notification preference until you change them. Activity includes time, action type, app, agent and outcome. Old entries are pruned after seven days at startup and when new actions arrive. The history does not save input text, screen text or screenshots. |
| Paired phone | The Android Keystore holds the phone signing key. App-private storage holds each paired computer’s name, Tailscale IPv4 and public key until revocation or replacement. |
| Paired computer | The local file `~/.fingertip/paired-phone.json` stores one phone name, IP, device ID if discovered, both public keys and the computer’s unencrypted private key. POSIX permissions restrict the file to its owner. Keep it private. Pairing another phone replaces this file. |
| Manual access | The CLI or stdio adapter reads the phone IP and token from its environment without saving them. Your MCP client may store credentials and results. |

## How to stop or delete

- Pause control to stop new commands. Pause resets when the app process restarts. Disable Fingertip in Android Accessibility for a lasting stop.
- In **App access**, turn off individual apps or lock screen previews. Use **Recent activity → Clear** to remove local history.
- Use **Stop paired access** to disconnect all paired computers or **Revoke this computer** to remove one. To erase the desktop key, close the client and delete `~/.fingertip/paired-phone.json`. Revoke the corresponding computer on Android even if you already deleted the file.
- For manual access use **Stop and revoke token**, then remove the token from the client. Upgrading leaves any legacy pairing records unused. Android’s Clear storage removes all Fingertip data, including those records, activity and grants. Old Mac service files in `~/.fingertip` are separate. See [migration notes](desktop/README.md#upgrading).
- Deleting local history cannot retract a message or clear a copy already sent to your agent, its provider or another app.
