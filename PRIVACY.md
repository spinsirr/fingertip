# Fingertip privacy notice

Fingertip lets an AI agent on a paired computer read and use apps you choose on your Android phone. Allow only apps whose screen content you can share with the agent. Keep work data, health information, identity documents, passwords, verification codes and payments private. Filters can miss content.

## What your agent can see and do

| Your choice | What a paired computer can request |
| --- | --- |
| Accessibility on, phone locked | Time, battery level when available, screen dimensions, rotation and lock state |
| Lock screen notifications on | Also visible notification previews that Fingertip can match to allowed apps |
| An app enabled in App access | Its name, screen text, controls and positions. The agent can open it, tap, scroll and enter text while unlocked. |
| Allow once for an image | A screenshot of the active app window on Android 14 or later |
| Pause or turn off Accessibility | No new screen reads or actions. A paired computer may still have device and connection information. |

App access starts off. The same grants apply to every paired computer and its local agents. Fingertip uses Android Accessibility for screen content and actions. It checks for sensitive fields and text, omits editable values and stops on suspected sensitive screens. Recognized actions such as sending, deleting and submitting need your approval on the phone. Only approve actions you understand. An app can give a control a misleading label or change what it does.

## Where data goes

Fingertip connects the phone and computer through your Tailscale network. Fingertip operates no cloud relay or model. Tailscale handles network connectivity under its own terms. Fingertip checks network addresses, DNS names and device membership to verify the connection.

Local MCP clients on the paired computer can request results. An agent may send results, including screen content and approved images, to its AI provider. Pairing with an agent can also put the single-use QR code in its conversation. Use the local setup flow to keep the code out of chat. Check your agent and provider settings for storage and deletion. Actions such as sending a message can share data with the destination app and its recipients.

## What stays on your devices

| Location | Data and retention |
| --- | --- |
| Phone | App grants and notification preference until revoked or the final computer is removed. Activity includes time, action type, app, agent and outcome. Old entries are pruned after seven days at startup and when new actions arrive. The history does not save input text, screen text or screenshots. |
| Phone and computer | Pairing IDs, device names, addresses and connection secrets remain until removed on each side. The computer also stores phone model, Android version and pairing time. |
| Computer | Local setup images and service diagnostics in `~/.fingertip` can remain until replaced or removed. Pairing tokens expire after five minutes or one use. |

## How to stop or delete

- Pause control to stop new commands. Pause resets when the app process restarts. Disable Fingertip in Android Accessibility for a lasting stop.
- In **App access**, turn off individual apps or lock screen previews. Use **Recent activity → Clear** to remove local history.
- Remove a computer in Fingertip and remove the phone from that computer to delete both pairing records. Removing the last computer on the phone also clears activity and grants.
- Deleting local history cannot retract a message or clear a copy already sent to your agent, its provider or another app.
