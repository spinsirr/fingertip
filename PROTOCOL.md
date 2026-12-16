# Fingertip protocol v2

v2 replaces the JSON node list with a text tree, returns the new tree after each action, merges `tap_node` and `long_press` into `tap`, removes `screen_info`, adds `scroll`, and adds a `code` to each failed result. The phone app and the Mac service ship together; the QR `v` is 2.

A Mac agent controls an Android phone through the Fingertip app.
Each phone opens a separate connection to each paired Mac. Each Mac can serve multiple phones.
All devices must use the same Tailscale tailnet with MagicDNS enabled.

## Transport

- The Mac server listens with WebSocket on its Tailscale IPv4 address only, port `8765`, path `/ws`.
  It must not listen on any other interface. If Tailscale is down, the server exits with an error.
- Tailscale (WireGuard) encrypts the link. The app layer adds pairing and authentication, because a tailnet can hold devices of other people.
- Every message is one JSON text frame.
- The phone reconnects with backoff (1 s, 2 s, 4 s … max 30 s) whenever the link drops.

### Tailnet checks

The Mac checks its Tailscale profile, DNS name and address before it issues a code.
It checks the actual remote address against the current Tailscale device list before it accepts a connection or serves the APK.
An address must belong to one direct member with the local MagicDNS suffix.
The Mac rejects shared devices and addresses that only match a subnet route.
The Mac checks again at authentication, before each command and at each heartbeat.
It refuses access if it cannot check membership. A failed check closes an open socket with 4403.

Android binds each socket to the active VPN. It disables proxies and redirects.
The VPN must have a Tailscale IPv4 address, the Tailscale DNS server and a single tailnet search domain.
Each saved Mac name must use this domain. Its MagicDNS record must resolve to the exact IPv4 address in the URL.
The app trusts the local VPN and its DNS answers.

## Pairing (once)

1. The Mac makes a pairing token: 32 random bytes, base64url, single use, valid for 5 minutes.
2. The Mac shows a QR code with this JSON:
   ```json
   {"v":2,"url":"ws://100.64.0.8:8765/ws","token":"<base64url>","name":"Mac","dnsName":"mac.example.ts.net"}
   ```
3. The app checks the address and connects to `url`. It sends the token only if the challenge matches the QR code’s `dnsName`.
   ```json
   {"type":"pair","token":"<token>","deviceName":"REDMI Turbo 4 Pro","model":"25053RT47C","androidSdk":36}
   ```
4. The Mac replies, and then treats the connection as authenticated:
   ```json
   {"type":"paired","deviceId":"<uuid>","deviceSecret":"<32 random bytes, base64url>","serverName":"example-mac"}
   ```
   A wrong or expired token: the Mac sends `{"type":"error","code":"bad_token"}` and closes with code 4401.
5. The Mac keeps devices in `~/.fingertip/devices.json` (mode 0600). The phone stores one private record per URL.
   Each record contains `url`, `dnsName`, `serverName`, `deviceId` and `deviceSecret`. A new scan for that URL replaces only that record.

## Authentication (each connection after pairing)

1. The Mac sends `{"type":"challenge","nonce":"<nonce>","dnsName":"mac.example.ts.net"}`.
2. The phone verifies the name and address. It sends `{"type":"auth","deviceId":"<uuid>","mac":"<HMAC of nonce>","phoneNonce":"<phone nonce>"}`.
3. The Mac sends `{"type":"ready","proof":"<HMAC of ready:phoneNonce:nonce:dnsName>"}`.
   The phone verifies the proof before it accepts commands. Each nonce contains 32 random bytes in unpadded base64url.
   Each HMAC uses SHA-256, the decoded device secret and UTF-8 text. Both sides encode the result in lowercase hex.
4. For invalid credentials, the Mac sends `{"type":"error","code":"bad_auth"}` and closes with 4401.
   The phone stops reconnecting to that Mac and shows "Pair again".

Update the Mac first. Older phones omit `phoneNonce` and receive a plain `ready`.
Android migrates an old record without a DNS name. It saves the verified challenge name only after the Mac proves its identity.

## Commands (Mac → phone)

Request: `{"type":"cmd","id":"<string>","name":"<command>","args":{...},"controller":"<opaque string>"}`
Reply: `{"type":"result","id":"<same id>","ok":true,"data":{...}}`
or `{"type":"result","id":"<same id>","ok":false,"code":"<error code>","error":"<message>"}`.
The phone answers every command. It never drops a command without a result.

### Phone control

The Mac gives each MCP session a random `controller` and uses it in every command from that session.
Each stdio bridge has its own MCP session. The MCP session ID stays on the Mac.
The phone rejects a missing or blank `controller` with `bad_args`. Update the Mac service if it sends commands without `controller`.

A phone gives control to one Mac and one `controller` at a time. It keeps control while their commands run.
The phone releases control 30 seconds after the last command completes.
Pause applies to all Macs. A disconnect releases control only if that Mac owns it.
Other sessions must wait for outstanding commands to finish.
A command from another controller gets `busy` while the phone is under control. The phone does not queue that command.
`phone_status` remains available because it does not send a command to the phone.

### Phone privacy controls

All app grants start off, including on upgrade. The phone checks grants for every connected Mac. The phone runs one command at a time, including during local approval. A second request receives `busy`. A new controller cannot reuse node IDs.

While locked, only `ui_tree` is available. It returns a header with `package=none locked=yes` (size and rotation between them), time and available battery level. Optional notification lines come from visible Android System UI fields with one matching allowed app label. No node IDs, keyboard, screenshot or control is available. Unknown layouts can yield no previews.

An unlocked phone reads only the active app window. It omits editable values and refuses suspected credentials, OTPs and payment screens. Long presses, coordinate taps, raw swipes, unlabeled taps, recognized risky controls and screenshots require one local approval. The dialog expires after 10 seconds. The phone checks the session, lock, window and tree again before proceeding. Filters are heuristic. See [Privacy](PRIVACY.md).

### Error codes

`error` is one or more full sentences; extra lines (the candidates of `ambiguous`) follow the first. The Mac tool result is `isError: true` with the text `<code>: <first line> <next step>`, then the extra lines. A result without `code` becomes `internal`.

| code | sent by | when | next step the Mac gives |
|---|---|---|---|
| `locked` | phone | any command except `ui_tree` while locked | Only the owner can unlock the phone. |
| `sensitive` | phone | protected content or action | Stop and let the owner handle it privately. |
| `declined` | phone | local review denied or expired | Stop. Do not retry. |
| `paused` | phone | the user paused control | Stop and tell the user. |
| `busy` | phone | another MCP session controls the phone | Stop. Try again only after the other agent releases the phone. Do not retry automatically. |
| `blocked_app` | phone | missing app grant or protected app | Leave the step to the owner. Home and launching an allowed app can leave a blocked screen. |
| `stale_node` | phone | the id is not in the latest tree, or the node left the screen | Read the tree again and use a new id. |
| `no_match` | phone | no node matches the tap `text` | Read the tree and tap by id, or by x and y. |
| `ambiguous` | phone | the tap `text` resolves to more than one target; the candidates follow | Tap one of these by id. |
| `no_window` | phone | no window content | Wait and read the tree again. |
| `not_installed` | phone | `launch` finds no launcher activity | Check the package with phone_list_apps. |
| `launch_blocked` | phone | after `launch`, another app is still in front (the system refused the background start) | Ask the owner to open the app. |
| `not_scrollable` | phone | `scroll` finds no scrollable target | Pass a node with the scroll flag, or use phone_swipe. |
| `not_editable` | phone | `type` finds no focused or editable node | Tap the field first, or pass an editable nodeId. |
| `secure_window` | phone | the screen blocks screenshots | Use phone_ui_tree. |
| `action_failed` | phone | the system refused the action or gesture | Read the tree, then try another target or way. |
| `bad_args` | phone, Mac | wrong arguments | Fix the arguments. |
| `unsupported` | phone, Mac | the app does not know the command or field | Ask the user to update the app. |
| `internal` | phone, Mac | a bug | Tell the user. |
| `no_phone` | Mac | no phone link | Call phone_status. |
| `disconnected` | Mac | the link dropped or was replaced during the command | Call phone_status; the action may have run. |
| `timeout` | Mac | no result in time | Check with the owner before repeating a command. |

Coordinates are physical screen pixels of the current rotation. `rotation` is in degrees (0, 90, 180, 270).
The Mac waits 20 s for taps, swipes and screenshots, 45 s for `scroll` with `untilText`, and 15 s otherwise.

| name | args | data |
|---|---|---|
| `screenshot` | `{"maxSide":1280,"marks":false}` (optional) | `{"jpeg":"<base64>","width","height","scale","tree"?}` — `scale` = screenshot px / screen px. Requires Android 14+, a readable app window with no editable fields and approval. With `marks`, see Marks. |
| `ui_tree` | `{"bounds":false}` (optional) | `{"tree":"<text>"}` |
| `tap` | one of `{"id"}`, `{"text"}`, `{"x","y"}`; optional `"long":false`, `"ms"` | action result, plus `"target"` (the tapped node's line without its id) for `id` and `text` |
| `swipe` | `{"x1","y1","x2","y2","ms":300}` | action result |
| `scroll` | `{"direction":"up"\|"down"\|"left"\|"right","id"?,"untilText"?}` | action result, plus `"target"`, `"outcome"`, `"scrolls"`, `"swiped"`, `"found"`? (see Scroll) |
| `type` | `{"text","nodeId"?}` | action result — sets the text of `nodeId`, or of the focused editable node. Unicode, Chinese included. |
| `key` | `{"key":"back"\|"home"}` | action result |
| `launch` | `{"package"}` | action result |
| `list_apps` | `{}` | `{"apps":[{"package","label"}]}` — allowed launcher apps only |

### Action result

`{"settled":true,"tree":"<text>"}`. After the action, the phone waits until no window event (content, state, windows or scroll change) comes for 300 ms.
`launch` of an app that is not in front first waits for an event from that package.
The wait stops after 3 s; then `settled` is `false` and the screen can still be changing.
`tree` is read after the wait, as `ui_tree` without bounds.

### Tree text

```
screen: package=com.example.notes size=1080x2400 rotation=0 locked=no
[0] FrameLayout desc="Search bar" (click)
  [1] EditText "" hint="Search apps" (edit, focused)
[2] RecyclerView (scroll)
  [3] LinearLayout (click)
    [4] TextView "Wi-Fi"
  [5] Switch "Bluetooth" (click, unchecked)
```

- Line 1: foreground package (`none` if unknown), screen size in pixels, rotation, locked `yes`/`no`.
- Then one line for each visible node that has text, a description, or an action (click, long-click, edit, scroll, check), in window order.
- Indent: two spaces for each listed ancestor. Nodes that are not listed add no indent.
- A line: `[id] Class "text" desc="…" hint="…" (flags)`. `Class` is the simple class name. Text shows when it is set or the node is editable; `desc` shows when it differs from the text. Text longer than 200 characters is cut. Flags: `click`, `long-click`, `edit`, `scroll`, `checked`/`unchecked`, `focused`, `disabled`.
- With `bounds:true`, each line ends with `bounds=[l,t,r,b]`.
- Blocked apps return a header without an app name and a `blocked:` message. All node IDs are invalidated.

A node `id` is a non-negative integer. Node ids are valid until the next tree, from `ui_tree` or from an action result.

### Tap target

- `id`: the node with this id in the latest tree.
- `text`: case-insensitive match on the text or description of the nodes in the latest tree (the phone reads a tree first if it has none). Exact matches win over substring matches. If no node matches, the command fails with `no_match`. If the matches resolve to more than one target, it fails with `ambiguous`, and the error lists the candidates.
- The phone runs `ACTION_CLICK` (`ACTION_LONG_CLICK` if `long`) on the node or its nearest listed ancestor that is clickable (long-clickable). If none is, it taps the node's center with a gesture of `ms`.
- `x`,`y`: a gesture at the point. `ms` defaults to 50, or 600 if `long`.

### Scroll

- Target: the node `id` from the latest tree, or its nearest listed scrollable ancestor. With no `id`, the phone reads a new tree and takes the scrollable node with the largest area. No target: the command fails with `not_scrollable`.
- `down` shows the content below, as when you scroll a page down. `right` shows the content to the right.
- Action: the directional action (`ACTION_SCROLL_UP`/`DOWN`/`LEFT`/`RIGHT`) if the node offers it. If the node offers other directional actions only, it cannot move this way. Otherwise `ACTION_SCROLL_FORWARD` (down, right) or `ACTION_SCROLL_BACKWARD` (up, left). A node offers a scroll action only while it can move that way.
- If the node offers no scroll action at all, the phone swipes across the middle half of the node, and `swiped` is `true`.
- One scroll, or with `untilText` up to 10. After each scroll the phone waits for the screen to settle and reads the tree. It stops when the node refuses the action or the tree does not change.
- `untilText` matches the text or description of a node, as a tap by `text` does. The phone checks the tree before the first scroll too.
- `outcome`: `moved` (one scroll moved), `end` (the node did not move), `found` (`found` is the matched line, with its id in `tree`), `limit` (10 scrolls and no match). `scrolls` counts the scrolls that moved. `target` is the scrolled node's line without its id.

### Marks

With `"marks":true` the phone reads a new tree first (new node ids, as `ui_tree`), then captures only the active app window and asks for local approval. It draws each listed node's bounds and a filled label with the node id, in five colors by id. A label goes at a corner of its box, outside first, where it covers the fewest other labels and text nodes. `tree` is the tree text without bounds.

## Close codes

| code | sent by | meaning | phone does |
|---|---|---|---|
| 4401 | Mac | bad token, bad auth, or unpaired | stops reconnecting, shows "Pair again" |
| 4000 | Mac | a newer authenticated link replaced this one | ignores it if this is not its current socket; otherwise reconnects with backoff |
| 4408 | Mac | no `pair` or `auth` within 10 s | reconnects with backoff |
| 1002 / 1003 | Mac | bad frame | reconnects with backoff |

The Mac keeps one live link for each device. A new authenticated link of a device replaces only that device's old link.

## Several phones

The Mac can pair several phones. Each paired phone can stay connected at the same time as the others.

- A phone's name is the `deviceName` it sends in `pair`. The Mac keeps it in `devices.json`.
- A link that closes fails only the commands sent on that link.
- Unpairing a phone closes only that phone's link (4401).

Each phone tool takes an optional `device`. The Mac picks the phone in this order:

1. A paired device id that is equal to `device`.
2. A paired phone whose name is equal to `device`, case-insensitive.
3. A paired phone whose device id starts with `device`.

With no `device`, the Mac uses the only connected phone. These errors can occur. The agent sees them as `code: text`, as in the error codes section:

| code | when | text |
|---|---|---|
| `no_phone` | no `device`, and no phone is connected | `No phone is connected.` and the next step from the error codes table |
| `ambiguous_device` | no `device`, and more than one phone is connected | `More than one phone is connected. Give device as a name or id: <name> (<id>), …` |
| `ambiguous_device` | `device` matches more than one paired phone | `"<device>" matches more than one paired phone. Give the device id: <name> (<id>), …` |
| `unknown_device` | `device` matches no paired phone | `No paired phone matches "<device>". Paired phones: <name> (<id>), …` |
| `not_connected` | the matched phone is paired but not connected | `<name> (<id>) is not connected. Call phone_status.` |

`phone_status` lists each paired phone with `name`, `deviceId`, `connected`, `model`, `androidSdk` and `pairedAt`.

## Keepalive

The Mac sends a WebSocket ping every 20 s. The phone treats 60 s with no frame as a dropped link.

## Agent name

A `cmd` can have an optional `"client"` string: the `clientInfo.name` that the agent sent in its MCP `initialize` request, for example `"claude-code"`.
The stdio bridge connects with the name of the agent that started it.
The phone shows the name in its activity list only. A `cmd` without `client` runs the same way.
