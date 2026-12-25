# XMPP Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

XMPP (RFC 6120, RFC 6121, RFC 7590, RFC 7622) is the mature open federated messaging standard extended via XEPs. The latest official compliance profile is **XMPP Compliance Suites 2023 (`XEP-0479`)**, which defines Core, Web, IM, and Mobile categories.

### Target Specifications & Extensions
| Area | XEPs / RFCs | Notes |
| --- | --- | --- |
| Core & Mobile | RFC 6120/6121/7590, `XEP-0198` (Stream Management), `XEP-0352` (CSI), `XEP-0280` (Carbons), `XEP-0313` (MAM), `XEP-0357` (Push — optional UnifiedPush) | Reliable mobile delivery, battery efficiency, multi-device sync |
| E2EE | `XEP-0384` (OMEMO 0.3 `eu.siacs.conversations.axolotl` + OMEMO:2 `urn:xmpp:omemo:2`), `XEP-0420` (SCE), `XEP-0454` (OMEMO Media Sharing) | Default E2EE for 1:1 and private MUCs; dual-namespace interop across Conversations, Monocles, and Dino |
| Media & Rich Text | `XEP-0363` (HTTP File Upload), `XEP-0393` (Message Styling), `XEP-0333` (Displayed Markers), `XEP-0085` (Chat States), `XEP-0066` (OOB) | Encrypted media (`aesgcm://`), voice notes, styling, read receipts, typing |
| Edits & Reactions | `XEP-0308` (Last Message Correction), `XEP-0424` (Message Retraction), `XEP-0444` (Message Reactions), `XEP-0461` (Message Replies) | Modern chat UX matching Monocles/Conversations/Dino |
| Group Chats (MUC) | `XEP-0045` (MUC), `XEP-0402` (PEP Native Bookmarks / Bookmarks 2), `XEP-0421` (Anonymous Occupant IDs) | Public channels & private OMEMO-enabled groups |
| Calls & File Transfer | `XEP-0166` (Jingle), `XEP-0167` (Jingle RTP), `XEP-0176` (ICE-UDP), `XEP-0234` (File Transfer), `XEP-0353` (Jingle Message Initiation), `XEP-0272` (MUJI), `XEP-0482` (Call Invites) | In-app 1:1 A/V calls, multi-party MUJI, P2P file transfer via WebRTC |

## 2. Reference Clients Studied (Feature Reference Only)

- **Monocles Chat** (GPL-3.0, Conversations fork): Reference for rich modern XMPP UX (reactions, replies, voice messages, message styling, stickers, OMEMO:2 progress, rich media previews).
- **Conversations** (GPL-3.0): Gold standard for Android XMPP battery efficiency, Stream Management, CSI, MAM gap sync, Jingle RTP reliability, and OMEMO UX.
- **Dino** (GPL-3.0): Clean modern desktop XMPP UX reference for threading/replies, reactions, call flow, and encryption trust states.

## 3. Candidate Libraries Comparison

| Library | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| **`org.igniterealtime.smack:smack-android` (+ modular artifacts)** | **`4.5.0`** (released `2026-09-15`; `4.6.0-alpha1` in dev) | **Apache-2.0** (core & most modules); `smack-omemo-signal` pulls `libsignal-protocol-java` (**GPL-3.0-only**) | Very active (`pushed 2026-12-14`, 2,425 stars) | Pure JVM (Smack); WebRTC media adds **`19.65 MB`** 4-ABI AAR (`io.getstream:stream-webrtc-android:1.3.10`, shared with MatrixRTC if LiveKit is used) | **Excellent** — `minSdk = 26` (`SMACK-951`); stable modular connection architecture in 4.5.0; mature PEP/MAM/MUC/Carbons/SM/Upload/OMEMO APIs |
| `xmpp-rs` (Rust) | Rolling | MPL-2.0 | Active | Rust `.so` via custom UniFFI | Moderate — narrower XEP coverage than Smack; would require custom UniFFI bindings + custom OMEMO + custom Jingle |
| Conversations' internal stack | Forked | GPL-3.0 | Active | Pure Java | Poor for embedding — tightly coupled to Conversations' SQLite, foreground service, and UI state; high merge burden |

## 4. Recommended Choice & Rationale

**Choice: Ignite Realtime Smack `4.5.0`** (`smack-android`, `smack-tcp`, `smack-im`, `smack-extensions`, `smack-experimental`, `smack-omemo`, plus `smack-omemo-signal` under GPLv3/AGPLv3) **+ custom Smack extension providers for newer XEPs + `io.getstream:stream-webrtc-android:1.3.10` for Jingle RTP / MUJI.**

Why:
1. **Verified modern Android support:** Smack `4.5.0` explicitly targets Android API 26+, supports RFC 7395 WebSocket and modular TCP/TLS connections, and ships active fixes through December 2026.
2. **License alignment (depends on Step 2.6 Q1):**
   - Under **GPL-3.0-or-later** or **AGPL-3.0-or-later**, `smack-omemo-signal` can be used directly (Apache-2.0 + GPL-3.0 compatible per Ignite Realtime's licensing note).
   - Under **Apache-2.0 / MIT**, `smack-omemo-signal` cannot be linked; we would need a clean-room Double Ratchet implementation behind Smack's `OmemoService` SPI (significantly higher effort and audit surface).
3. **Filling Smack XEP gaps cleanly:** Where Smack 4.5.0 lags (e.g., `XEP-0444` reactions, `XEP-0461` replies, `XEP-0424` retraction, `XEP-0454` `aesgcm://` media helpers, `XEP-0353` Jingle Message Initiation, and OMEMO:2 `urn:xmpp:omemo:2` wire support), Smack's modular `ExtensionElementProvider` API makes adding focused, unit-tested providers straightforward.
4. **Shared WebRTC stack:** `io.getstream:stream-webrtc-android:1.3.10` (Apache-2.0, `19.65 MB` 4-ABI) powers both XMPP Jingle/MUJI and MatrixRTC (`livekit-android`) without duplicating `libwebrtc.so`.

## 5. Self-Contained Compliance & Android Integration Notes

- **OMEMO Store Persistence:** Persist identity keys, signed pre-keys, pre-keys, sessions, and trust decisions inside BirMessenger's SQLCipher-encrypted Room database (never plaintext files).
- **Calls & Telecom:** Route Jingle incoming/outgoing A/V calls through `androidx.core:core-telecom:1.1.0` for lock-screen/Bluetooth/call-hold handling. Use TURN/STUN discovered via `XEP-0215` (External Service Discovery).
- **DNS SRV + Direct TLS:** Implement RFC 6120 SRV (`_xmpp-client._tcp`) and `XEP-0368` (`_xmpps-client._tcp`) resolution on Android (via Smack + `minidns-android`). Enforce TLS 1.2+/1.3 certificate validation.
- **No FCM dependency:** Rely on `XEP-0198` Stream Management resumption + `XEP-0352` CSI inside `ConnectionForegroundService`, with optional `XEP-0357` UnifiedPush registration when the user has a UnifiedPush distributor installed.
- **Protocol-native capabilities preserved:** MUC affiliations/roles/subject/nick, PEP Bookmarks 2, OMEMO device lists & QR fingerprint verification, raw stanza/PEP metadata where needed, and Jingle call quality/mute/camera switching.

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| OMEMO 0.3 vs OMEMO:2 (`urn:xmpp:omemo:2`) interop across Conversations, Monocles, and Dino | Ship OMEMO 0.3 first in M3 vertical slice; add dual-namespace OMEMO:2 + `XEP-0420` SCE negotiation with clear per-contact device capability detection |
| Smack `XMPPTCPConnection` legacy APIs vs modular architecture | Use Smack 4.5.0 modular connection architecture; isolate behind `XmppSession` wrapper so upstream updates stay localized |
| `smack-omemo-signal` GPL-3.0 copyleft obligation | Confirm license in Step 2.6 Q1 before adding dependency |
| Battery drain from persistent XMPP stream | Use `XEP-0352` CSI (`inactive` on screen off), tuned `XEP-0198` ack timeouts, and Doze-aware alarm ping intervals |
