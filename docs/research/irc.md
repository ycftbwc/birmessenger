# IRC / IRCv3 Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

IRC remains a low-overhead, federated, real-time chat protocol standardized via RFC 1459 / RFC 2812, modern IRC client docs (`modern.ircdocs.horse`), and the **IRCv3** specification suite. Unlike legacy IRC, modern IRCv3 + bouncers deliver near-modern-messenger ergonomics (history sync, read markers, replies, reactions, typing indicators, multi-line messages, strong SASL auth) over a line-oriented UTF-8 wire protocol.

### Target Specifications & Extensions
| Category | Spec / Capability | Status | Purpose |
| --- | --- | --- | --- |
| Core & Auth | `cap-3.2`, `cap-notify` | Ratified | Capability negotiation & dynamic updates |
| Core & Auth | `sasl` (`PLAIN`, `EXTERNAL`, `SCRAM-SHA-256`) | Ratified | Account authentication (incl. TLS client certs) |
| Transport Security | `sts` (Strict Transport Security) | Ratified | Automatic upgrade & enforcement of TLS |
| Transport Security | TLS on port 6697 with SNI | Standard | Default encrypted transport (+ optional TOFU cert pin) |
| Identity & Presence | `account-tag`, `account-notify`, `away-notify`, `extended-join`, `multi-prefix`, `chghost`, `setname`, `userhost-in-names`, `bot`, `invite-notify` | Ratified | Accurate account identity, away status, host/nick tracking |
| Messaging & Framing | `utf8only`, `message-tags`, `server-time`, `msgid`, `batch`, `echo-message`, `labeled-response`, `standard-replies` | Ratified | Reliable UTF-8, timestamps, dedup IDs, request/response correlation |
| History & Sync | `draft/chathistory` (`LATEST`, `BEFORE`, `AFTER`, `BETWEEN`, `AROUND`, `TARGETS`) | Draft (widely deployed) | Server/bouncer history playback & pagination |
| History & Sync | `draft/read-marker` (`MARKREAD`) | Draft (widely deployed) | Cross-device read position synchronization |
| Rich Interactions | `draft/multiline` | Draft (widely deployed) | Multi-line messages sent/received as one logical message |
| Client-Only Tags | `+typing`, `+reply`, `+draft/react`, `+draft/channel-context` | Client tags | Typing indicators, threaded replies, emoji reactions |
| Bouncer (soju) | `soju.im/bouncer-networks`, `soju.im/bouncer-networks-notify`, `BOUNCER LISTNETWORKS/ADDNETWORK/DELNETWORK` | soju ext | First-class multi-network multiplexing over a single TLS connection |
| Bouncer (ZNC) | `znc.in/playback`, `znc.in/self-message`, `znc.in/batch/playback` | ZNC ext | Legacy/modern ZNC backlog replay |

## 2. Reference Clients Studied (Feature Reference Only)

- **Goguma** (`codeberg.org/emersion/goguma`): Mobile-first client by the author of `soju`. Gold-standard reference for mobile battery efficiency, `soju` multi-network UX, `chathistory`, `read-marker`, and compact channel navigation.
- **Halloy** & **Gamja**: Modern desktop/web IRCv3 clients demonstrating clean `draft/multiline`, `labeled-response`, `standard-replies`, and client-only tags (`+reply`, `+draft/react`, `+typing`).
- **Quassel / Revolution IRC / The Lounge**: Android & web UX patterns for nick completion, highlight rules, channel modes, lag monitoring, and scrollback ergonomics.

## 3. Candidate Libraries Comparison

| Library | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| `org.kitteh.irc:client-lib` (KICL) | `9.0.0` (2024-07-20); `10.0.0-SNAPSHOT` | MIT | Repo pushed `2026-12-05`; last stable release `2024-07-20` (v10 unreleased) | Pure JVM, **heavy Netty transitive footprint** (~2–4 MB DEX bloat) | Moderate — good IRCv3.1/3.2, but incomplete `draft/chathistory`, `draft/multiline`, `draft/read-marker`, `+reply`/`+draft/react`/`+typing`, and `soju` `BOUNCER`; callback/MBassador API clashes with Kotlin Flows |
| `pircbotx/pircbotx` | `2.3` (2022) | GPL-3.0 | Stale (no modern release since 2022) | Pure JVM | Poor — lacks modern IRCv3 drafts, `soju` extensions, and coroutine lifecycle |
| `csmith/KtIrc` | Early-stage | MIT | Experimental | Pure JVM | Poor — incomplete IRCv3 support, not production-hardened |
| **Custom Kotlin Coroutines IRCv3 Engine** | In-repo (`:protocol:irc`) | Matches app license | Owned & maintained inside BirMessenger | **0 B native libs**, zero Netty (~1,200–1,800 LOC Kotlin) | **Excellent** — tailored for Android Doze/sockets, coroutines/`Flow`, full IRCv3 drafts, and `soju`/ZNC bouncers |

## 4. Recommended Choice & Rationale

**Choice: Custom Kotlin Coroutines + `SSLSocket` IRCv3 Engine inside `:protocol:irc`.**

Why:
1. **Clean wire grammar:** IRCv3 framing (RFC line framing + IRCv3 message tags escaping + prefix + command + params + trailing) is ~300 LOC and straightforward to fuzz and exhaustively unit-test on the JVM.
2. **Complete IRCv3 & Bouncer Parity:** No existing Android-friendly library implements the full combination of `draft/chathistory`, `draft/read-marker`, `draft/multiline`, `labeled-response`, `+reply`/`+draft/react`/`+typing`, `SCRAM-SHA-256`, `STS`, ZNC playback, and `soju.im/bouncer-networks` (`BOUNCER` commands) cleanly.
3. **Footprint & License Cleanliness:** Eliminates Netty's mobile memory/DEX overhead and imposes zero third-party license constraints (compatible with GPL-3.0, AGPL-3.0, or Apache-2.0/MIT).
4. **Native Coroutine Lifecycle:** Integrates directly with BirMessenger's `ConnectionForegroundService`, exponential backoff, `PING`/`PONG` adaptive keepalives, and `ProtocolSession` `Flow` events.

## 5. Self-Contained Compliance & Android Integration Notes

- **Zero external apps or bouncers required:** Direct TLS connections to IRC networks work out of the box. Connecting to a user-operated `soju` or `ZNC` server is standard server-client connectivity (just like connecting to a Matrix homeserver or XMPP server).
- **TLS by default:** Port `6697` with platform trust store + SNI; `STS` upgrades persisted per server; explicit TOFU/certificate-pinning prompt only when the user opts into self-signed servers (never silently disabled).
- **Protocol-native capabilities preserved:** Channel modes (`+o`/`+v`/`+m`/`+i`/`+t`/`+k`/`+l`, topic, bans), WHOIS, raw slash commands (`/join`, `/part`, `/nick`, `/me`, `/msg`, `/mode`, `/topic`, `/kick`, `/ban`, `/quote`), bouncer network management (`BOUNCER LISTNETWORKS/ADDNETWORK/DELNETWORK`), and highlight/mention rules are exposed via typed `ProtocolExtension` actions rather than flattened away.
- **No E2EE claim:** IRC is transport-encrypted (TLS) only (`SecurityLevel.TRANSPORT_TLS`). The UI must clearly indicate transport encryption vs end-to-end encryption and never silently fall back from an E2EE protocol to IRC.
- **Unified Person linking:** An IRC nick on a specific network/bouncer-network maps to `PersonAddress(protocol = IRC, address = "nick@network")`. Multi-user IRC channels remain protocol-native conversations and are never merged across protocols.

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Parser edge cases with malformed IRCv3 tag escaping or non-UTF-8 bytes from legacy servers | Strict escaping/unescaping unit tests, lossy UTF-8 replacement decoding, fuzz test suite over malformed lines |
| Flood/rate limits when sending `draft/multiline` or long messages | Respect `ISUPPORT` (`LINELEN`, `MAXTARGETS`, `draft/multiline` byte/line limits); split gracefully when server lacks `draft/multiline` |
| Mobile TCP connection drops & battery drain | Adaptive `PING` interval tuned for screen-off/Doze, `NetworkCallback` instant reconnect, `chathistory` / `znc.in/playback` gap backfill on resume |
| `soju` vs direct-server identity collision | Scope all state, nicks, and `PersonAddress` values by `(accountId, bouncerNetworkId)` |
