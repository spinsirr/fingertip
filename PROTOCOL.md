# Direct MCP on Android

Android owns the tool definitions, validation and execution. Use a native Streamable HTTP client with custom bearer authentication or the [desktop stdio adapter](desktop/README.md). Both use the same endpoint. Discover tools using `tools/list`. See [McpEndpoint.kt](android/app/src/main/kotlin/dev/fingertip/mcp/McpEndpoint.kt) for the canonical schemas.

| Client setting | Value |
| --- | --- |
| URL | The exact numeric URL shown on the phone, such as `http://100.64.0.8:8766/mcp` |
| Authorization | `Bearer <temporary token>` on every request. In a dedicated bearer token field enter only the token. |
| Transport | HTTP/1.1 over the private Tailscale network, JSON responses, no server event stream |
| Protocol | 2025-11-25, 2025-06-18 or 2025-03-26 |

Tailscale provides transport encryption. Use the displayed URL directly without a proxy. Never forward the port to the internet. Keep incoming connections enabled for the trusted peer in Tailscale. If your client requires HTTPS, cannot set headers, sends an Origin header or uses chunked requests, this beta transport will not work with it.

## Pairing and authentication

The phone checks the active VPN address, DNS and tailnet suffix. Discovery uses the desktop Tailscale CLI's local status JSON. It filters for online Android peers with a Tailscale IPv4, skipping expired and sharee nodes. The OS field is a hint. Only the user's selection is contacted. A manually entered Tailscale IPv4 or displayed MCP URL also works. For discovered peers the adapter checks the saved Tailscale device ID again at startup.

- **Paired mode.** While unlocked, the owner opens a two-minute window for up to three offers. Other Tailscale peers allowed by the network can reach the pairing endpoints during this window. The phone closes it on success, dismissal or leaving the activity. Pairing alone does not change Android app grants.
- **Manual mode.** The owner enters one computer IPv4 address on the phone and transfers a random bearer token privately. This grant ends after one hour and cannot renew. Manual and paired listeners are mutually exclusive.

### Pairing protocol v1

All four endpoints accept JSON POSTs. Binary fields use unpadded base64url. The protocol is specific to Fingertip and has not received an independent security audit.

1. `/pair/start` and `/pair/finish` use [RFC 9382](https://www.rfc-editor.org/rfc/rfc9382) SPAKE2-P256-SHA256-HKDF-HMAC, desktop A and phone B. Both sides derive the scalar from six ASCII digits using PBKDF2-HMAC-SHA256 with salt `Fingertip-SPAKE2-v1`, 100,000 iterations and 48 bytes reduced modulo the curve order. The identities bind the computer name and signing key, and the selected phone IPv4 and signing key. The code stays local. After both confirmations, the desktop pins the phone key. The phone saves the desktop key and source IPv4 after verifying its proof.
2. `/auth/challenge` accepts a paired desktop key and fresh nonce from its recorded address. The phone signs both keys, its address and both nonces. The desktop verifies the pinned key and returns a role-specific signature to `/auth/token`. Signatures use P-256 ECDSA with SHA-256. Challenges are single-use for 30 seconds.
3. The phone issues a random 192-bit bearer token valid for an hour. The adapter renews on demand before expiry. Stopping invalidates all tokens. Revoking one computer invalidates its tokens and pending challenges. The phone remembers up to 16 computers, one per source IP. Re-pair if the computer address changes.

## MCP sessions

POST `initialize`, then send the returned `Mcp-Session-Id` on subsequent requests. DELETE ends that client session and releases its control. Paired adapters send `Fingertip-Retire-Token: 1` on DELETE to retire their own bearer token. Each session gets a separate controller. Up to 16 sessions can be open per computer. The server accepts JSON bodies of up to 64 KiB. Stopping direct access closes all sessions. The token also expires after one hour or when the Accessibility service stops.

`phone_status` confirms the direct connection. Screen operations use the phone’s app grants and approval checks. A session holds control until 30 seconds after its last command finishes. Another session can check status while waiting. Pausing or revoking access releases control. The phone may become unreachable while asleep. Do not repeat an action after a timeout until you have checked its result.
