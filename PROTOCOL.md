# Direct MCP on Android

Android owns the tool definitions, validation and execution. Use a native Streamable HTTP client with custom bearer authentication or the [desktop stdio adapter](desktop/README.md). Both use the same endpoint. Discover tools using `tools/list`. See [McpEndpoint.kt](android/app/src/main/kotlin/dev/fingertip/mcp/McpEndpoint.kt) for the canonical schemas.

| Client setting | Value |
| --- | --- |
| URL | The exact numeric URL shown on the phone, such as `http://100.64.0.8:8766/mcp` |
| Authorization | `Bearer <temporary token>` on every request. In a dedicated bearer token field enter only the token. |
| Transport | HTTP/1.1 over the private Tailscale network, JSON responses, no server event stream |
| Protocol | 2025-11-25, 2025-06-18 or 2025-03-26 |

Tailscale provides transport encryption. Use the displayed URL directly without a proxy. Never forward the port to the internet. Keep incoming connections enabled for the trusted peer in Tailscale. If your client requires HTTPS, cannot set headers, sends an Origin header or uses chunked requests, this beta transport will not work with it.

The owner enters one trusted computer IPv4 address on the phone. The phone checks the current VPN address, DNS and tailnet suffix, restricts the source IP and checks a random bearer token. Direct access trusts the active VPN and the computer the owner selects. IP addresses can be reassigned. Stop direct access before switching devices or networks.

POST `initialize`, then send the returned `Mcp-Session-Id` on subsequent requests. DELETE ends that client session. Each session gets a separate controller. Up to 16 sessions can be open per grant. The server accepts JSON bodies of up to 64 KiB. Restarting direct access rotates the token and closes all sessions. The token also expires after one hour or when the Accessibility service stops.

`phone_status` confirms the direct connection. Screen operations use the phone’s app grants and approval checks. A session holds control until 30 seconds after its last command finishes. Another session can check status while waiting. Pausing or revoking access releases control. The phone may become unreachable while asleep. Do not repeat an action after a timeout until you have checked its result.
