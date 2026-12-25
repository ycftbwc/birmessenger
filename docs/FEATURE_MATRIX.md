# BirMessenger — Feature Matrix

> Snapshot: **2026-12-25** (`v0.1.0`, M0–M5 code complete). Core, serialization, static checks, lint, and R8 release packaging verified on CI; live-server & physical-device E2E testing pending.

## Legend
- **Priority:** `P0` = Core vertical slice (must ship), `P1` = Important parity feature, `P2` = Nice-to-have, `Won't` = Infeasible / legally blocked / non-self-contained (with explicit reason).
- **Status:** `Planned` · `In Progress` · `Done` · `Won't`

---

## 0. Core App & Cross-Protocol Features

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Multiple isolated identities (name, avatar, accounts, contacts, settings) | P0 | Done | M1: Room + SQLCipher + Identity switcher sheet (create/rename/switch/delete) |
| Person address book with unlimited protocol addresses | P0 | Done | M2: `:feature:contacts` + Room transactions |
| Manual drag-to-reorder protocol priority per person | P0 | Done | M2: accessible Up/Down reorder persisted in Room txn (drag polish M5) |
| Groups/tags with inheritable default protocol priority | P0 | Done | M2: `ProtocolPriorityEngine` + Group chips |
| Fallback rules (auto/suggest) with **never-silent-encryption-downgrade** | P0 | Done | M2: `ProtocolPriorityEngineTest` + `ConfirmDowngrade` dialog |
| Unified person timeline + per-protocol thread toggle | P0 | Done | M2: Room join + Unified/protocol filter chips |
| Protocol-native multi-party rooms pinned/tagged in unified inbox (never merged) | P0 | Done | M2: `UnifiedInboxAggregator` + pin toggle |
| Unknown sender -> "New person" / "Add to existing person" + manual merge/split | P1 | Done | M2: lossless transactional merge/split + sheet |
| Optional local-only Android Contacts import (permission-gated) | P1 | Done | M2: runtime `READ_CONTACTS` local name import |
| Unified inbox filters (identity, group, protocol, unread) & instant FTS search | P0 | Done | M2: `InboxScreen` + `FtsQuerySanitizer` + FTS4 |
| Optimistic sending, skeleton loading, offline/error states | P0 | Done | M1/M2: optimistic local message insert, `SkeletonConversationList`, `OfflineStatusBanner` |
| Material 3 dynamic color, light/dark, TalkBack, font scaling, i18n strings | P0 | In Progress | M1/M5: M3 dynamic color/light/dark/resources/contentDescriptions; full i18n & TalkBack device audit pending |
| Notifications with inline reply & mark-read | P1 | In Progress | M5: `MessageNotificationManager` + `RemoteInput` `InlineReplyReceiver` wired; mark-read action & device verification pending |
| Media picker, camera, voice messages, share-sheet target | P1 | Planned | M3/M5 |
| SQLCipher DB + Android Keystore key wrapping + no cloud backup | P0 | Done | M1: `sqlcipher-android 4.22.0` + `KeystoreKeyManager` + `allowBackup=false` |
| Encrypted local `.birmbak` backup/export/import (Argon2id + AES-256-GCM) | P1 | Done | M5: `BackupManager` + SAF export/restore UI + `BackupPayloadTest`; excludes Keystore secrets |
| Self-contained `ConnectionForegroundService` + Doze/NetworkCallback + WorkManager | P0 | Done | M1: `remoteMessaging|phoneCall|microphone` FGS + `AdaptiveKeepalivePolicy` |
| Optional UnifiedPush wake-up enhancement (zero hard dependency) | P2 | In Progress | M1: opt-in `UnifiedPushController` (`3.3.6`); protocol push hooks in M3/M4 |
| Optional biometric/PIN app lock & `FLAG_SECURE` | P2 | Planned | M5 |
| Guided in-app onboarding for every protocol (zero external app prompts) | P0 | Done | M3–M5: `:feature:onboarding` schema-driven forms for all 8 protocols + Custom Tabs OAuth2 + Settings `ROLE_SMS` opt-in |

---

## 1. IRC / IRCv3 (`:protocol:irc`)
*References studied: Goguma, Halloy, Gamja, Quassel, Revolution IRC, The Lounge.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Direct TLS connection (port 6697 default, SNI, cert verify + TOFU opt-in) | P0 | In Progress | Pure Kotlin `SSLSocket` engine in `:protocol:irc` (M4a) |
| `cap-3.2`, `cap-notify`, `sts`, `utf8only` | P0 | In Progress | `CAP LS 302` + `IrcStsPolicyParser` tested (M4a) |
| `sasl` (`PLAIN`, `EXTERNAL` client cert, `SCRAM-SHA-256`) | P0 | In Progress | `PLAIN` + `SCRAM-SHA-256` tested (M4a) |
| Send/receive channel & direct messages (`PRIVMSG`, `NOTICE`, `/me`) | P0 | Planned | |
| `message-tags`, `server-time`, `msgid`, `batch`, `echo-message`, `labeled-response`, `standard-replies` | P0 | Planned | |
| `account-tag`, `account-notify`, `away-notify`, `extended-join`, `multi-prefix`, `chghost`, `setname`, `userhost-in-names`, `bot`, `invite-notify` | P1 | Planned | |
| `soju` bouncer first-class (`soju.im/bouncer-networks`, `BOUNCER LIST/ADD/DELNETWORK`) | P0 | Planned | Single socket multiplexing |
| ZNC bouncer playback (`znc.in/playback`, `znc.in/self-message`, `znc.in/batch/playback`) | P1 | Planned | |
| `draft/chathistory` (`LATEST`, `BEFORE`, `AFTER`, `BETWEEN`, `AROUND`, `TARGETS`) | P0 | In Progress | `CHATHISTORY LATEST` wired in `IrcSession` (M4a) |
| `draft/read-marker` (`MARKREAD`) | P1 | Planned | Cross-device read sync |
| `draft/multiline` send & receive (with `LINELEN` split fallback) | P1 | In Progress | `IrcMultilineSplitter` tested (M4a) |
| Client-only tags: `+typing`, `+reply`, `+draft/react`, `+draft/channel-context` | P1 | Planned | |
| Protocol-native channel modes (`+o/+v/+m/+i/+t/+k/+l`), topic, bans, WHOIS, slash cmds | P1 | Planned | Exposed via `ProtocolExtension` |
| Nick completion & highlight/mention rules | P1 | Planned | |
| DCC file transfers / DCC chat | Won't | Won't | Exposes peer IP directly, unencrypted legacy protocol, unreliable behind mobile NAT; insecure for default messenger |

---

## 2. XMPP (`:protocol:xmpp`)
*References studied: Monocles Chat, Conversations, Dino. Compliance baseline: `XEP-0479` (2023).*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Account login (RFC 6120/6121, SRV + `XEP-0368` Direct TLS, SASL2/SCRAM) | P0 | In Progress | Smack `4.5.0` session + onboarding wired (M3) |
| 1:1 text messaging, presence, roster management | P0 | Planned | |
| `XEP-0198` Stream Management + `XEP-0352` CSI | P0 | In Progress | SM + resumption enabled in `XmppSession` (M3) |
| `XEP-0280` Message Carbons + `XEP-0313` MAM history sync | P0 | In Progress | Carbons + `MamManager` backfill wired (M3) |
| `XEP-0384` OMEMO 0.3 (`eu.siacs.conversations.axolotl`) + trust/QR verify | P0 | In Progress | `smack-omemo-signal` + file store + strict guard (M3) |
| `XEP-0384` OMEMO:2 (`urn:xmpp:omemo:2`) + `XEP-0420` SCE dual-namespace interop | P1 | Planned | Interop with Dino/Monocles |
| `XEP-0363` HTTP Upload + `XEP-0454` OMEMO encrypted media (`aesgcm://`) | P0 | In Progress | `XEP-0454` AES-256-GCM helper tested (M3) |
| `XEP-0045` MUC (public channels & private OMEMO groups) + `XEP-0402` Bookmarks 2 + `XEP-0421` Occupant IDs | P0 | Planned | |
| `XEP-0333` Displayed Markers + `XEP-0085` Chat States | P1 | Planned | |
| `XEP-0308` Last Message Correction (edits) | P1 | Planned | |
| `XEP-0424` Message Retraction | P1 | Planned | |
| `XEP-0444` Message Reactions + `XEP-0461` Message Replies | P1 | In Progress | Custom XML builders tested & wired in `XmppSession` (M3) |
| `XEP-0393` Message Styling (bold/italic/strike/code/quote) | P2 | Planned | |
| `XEP-0166`/`0167`/`0176`/`0353` Jingle 1:1 A/V calls + Telecom | P1 | In Progress | `XmppJingleCallController` + Telecom scaffold (M3) |
| `XEP-0234` Jingle File Transfer | P2 | Planned | |
| `XEP-0272` MUJI group calls / `XEP-0482` Call Invites | P2 | Planned | Shared WebRTC stack |
| `XEP-0357` Push Notifications (optional UnifiedPush) | P2 | Planned | Optional enhancer only |
| In-band account registration (`XEP-0077`) | P2 | Planned | |

---

## 3. Matrix (`:protocol:matrix`)
*References studied: Element X Android, FluffyChat.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Password login & OAuth2/OIDC SSO via Custom Tabs (`MSC3861`) | P0 | In Progress | `sdk-android 26.12.17` login/restore + Custom Tab button (M3) |
| Simplified Sliding Sync (`MSC4186`) room list & live sync | P0 | In Progress | `SyncService` + `roomListService` wired (M3) |
| 1:1 & room text messaging, optimistic send, pagination | P0 | In Progress | `Timeline` send/reply/paginate + downgrade guard (M3) |
| E2EE (`vodozemac` Olm/Megolm) enabled by default in DMs & private rooms | P0 | In Progress | Built into `sdk-android 26.12.17` + strict guard (M3) |
| Cross-signing, Secret Storage / Recovery Key Backup (`SSSS`), SAS Emoji & QR verification | P0 | Planned | |
| Replies, reactions, edits, redactions, read receipts, typing indicators | P1 | In Progress | Wired in `MatrixSession.performAction` (M3) |
| Encrypted attachments, images, video, voice messages | P0 | Planned | |
| Matrix Spaces hierarchy & room moderation/power levels | P1 | Planned | Protocol-native extension UI |
| Threads (`MSC3440`) & Polls | P1 | Planned | |
| In-app MatrixRTC (`MSC4143` + `MSC4195` LiveKit E2EE) 1:1 & group A/V calls | P1 | In Progress | `livekit-android 2.32.0` + `E2EEOptions` + Telecom (M3) |
| Matrix Push Gateway registration (optional UnifiedPush) | P2 | Planned | Optional enhancer only |
| Embedded HTML widgets / third-party iframe integrations | Won't | Won't | Security/sandbox scope & often point to external hosted apps (e.g., Jitsi); native calls replace call widgets |

---

## 4. Delta Chat (`:protocol:deltachat`)
*References studied: Delta Chat Android, Delta Chat Desktop (`chatmail/core` JSON-RPC).*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Embedded `deltachat-rpc-server` `v2.73.0` (JSON-RPC 2.0 over stdio) | P0 | In Progress | SHA-256 verified CI fetch + `DeltaChatRpcClient` (M4a) |
| `dcaccount:` (Chatmail instant relay) & `dclogin:` QR + manual IMAP/SMTP setup | P0 | In Progress | `DeltaChatUriParser` tested + wired (M4a) |
| 1:1 & group messaging with mandatory Autocrypt E2EE | P0 | Planned | |
| SecureJoin QR (`OPENPGP4FPR:`) contact verification & Verified Groups | P0 | Planned | |
| Replies, reactions, edits, delete/retract, read receipts (`MDN`) | P1 | Planned | |
| Images, files, voice messages | P0 | Planned | |
| Disappearing messages & broadcast lists | P1 | Planned | |
| Multi-device transfer / second-device QR & core backup export | P1 | Planned | |
| Polls & live location streaming | P2 | Planned | |
| Sandboxed in-app Webxdc (`.xdc`) mini-apps (strict offline WebView) | P2 | In Progress | `WebxdcSandboxConfigurator` + traversal tests (M4a) |
| `x86_64` prebuilt binary | P2 | Planned | Upstream v2.73.0 releases `arm64-v8a`/`armeabi-v7a` only; optional `cargo-ndk` CI recipe |

---

## 5. Email (`:protocol:email`)
*References studied: Thunderbird for Android / K-9 Mail, FairEmail.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| IMAP (`RFC 3501`/`9051`) + SMTP (`RFC 5321`/`8314`) TLS account setup | P0 | In Progress | `EmailSession` IMAPS/SMTPS wired (M4a) |
| OAuth2 / `XOAUTH2` / `OAUTHBEARER` via system browser / Custom Tabs (`AppAuth`) | P0 | In Progress | `EmailOAuthHelper` + redirect scheme wired (M4a) |
| `IDLE` (`RFC 2177`), `CONDSTORE` (`RFC 4551`), `QRESYNC` (`RFC 5162`), `UIDPLUS`, `MOVE`, `SPECIAL-USE` | P0 | Planned | Watchdog + `WorkManager` fallback |
| Conversation threading (`In-Reply-To`, `References`, JWZ-style) | P0 | In Progress | `EmailThreadResolver` tested (M4a) |
| Full normal email composer (Subject, To/Cc/Bcc, attachments, reply/reply-all/forward) | P0 | Planned | Never flattened to plain chat |
| Folder drawer, move/archive/delete/spam/star/read-unread | P1 | Planned | |
| Sanitized HTML / plaintext toggle, **remote images blocked by default**, raw headers viewer | P1 | In Progress | `EmailHtmlSanitizer` (Jsoup) tested (M4a) |
| Built-in OpenPGP (`RFC 9580`/`4880`, PGP/MIME `RFC 3156`) via `pgpainless-core 2.0.5` | P0 | In Progress | `OpenPgpEngine` round-trip tested (M4a) |
| Autocrypt Level 1 (`Autocrypt` & `Autocrypt-Gossip` headers, key gen/import/export) | P1 | In Progress | Autocrypt header encode/parse tested (M4a) |
| JMAP Core + Mail (`RFC 8620`/`8621`) + EventSource push | P1 | In Progress | OkHttp `JmapClient` wired (M4a) |
| S/MIME encryption & signing | P2 | Planned | |
| OpenPGP WKD / HKP keyserver lookup (explicit user toggle) | P2 | Planned | Privacy-preserving opt-in |

---

## 6. SIP (`:protocol:sip`)
*References studied: Linphone Android, Baresip Studio.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Multi-account SIP registration over TLS (`SIPS`) with `RFC 5626` Outbound | P0 | In Progress | `linphone-sdk-android 5.5.52` wired (M4b) |
| Audio calls (Opus, G.722, PCMU/PCMA) with ICE/STUN/TURN | P0 | Planned | In-app, zero external dialer |
| `SRTP` (`RFC 3711`) + **`ZRTP` (`RFC 6189`)** with SAS verification UI | P0 | In Progress | Mandatory ZRTP/SRTP + SAS `StateFlow` wired (M4b) |
| `SIP MESSAGE` (`RFC 3428`) instant messaging | P0 | In Progress | Wired in `SipSession` w/ strict guard (M4b) |
| Android Telecom framework (`androidx.core:core-telecom 1.1.0`) | P0 | Planned | Bluetooth, lock-screen, call hold |
| Video calls (VP8 / H.264) & camera switching | P1 | Planned | |
| DTMF dialpad (RFC 2833 / SIP INFO), hold/resume, mute, speaker | P1 | Planned | |
| Blind/attended call transfer & call history | P1 | Planned | |
| Optional `RFC 8599` SIP Push Notifications via UnifiedPush | P2 | Planned | Optional enhancer only |
| Custom codec priority, outbound proxy & STUN/TURN configuration | P1 | Planned | Protocol-native settings |

---

## 7. SMS / MMS & Encrypted SMS (`:protocol:sms`)
*References studied: Fossify Messages, QKSMS/QUIK, SMSecure (`org.jimvixx.smsecure` v1.5.2), Deku SMS (`v0.79.0`).*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Android Default SMS App Role (`RoleManager.ROLE_SMS` / API 26–28 intent) + 4 required components | P0 | In Progress | All 4 components + `DefaultSmsRoleHelper` wired (M4b) + Settings `ROLE_SMS` opt-in card (M5) |
| Send/receive plain SMS (single & multipart, delivery/sent reports, multi-SIM) | P0 | Planned | `SmsManager` |
| Paginated import/sync of existing `content://sms` & `content://mms` threads | P0 | Planned | |
| MMS send/receive (group MMS, images, APN config) | P1 | Planned | `FossifyOrg/mmslib` (Apache-2.0) |
| **Built-in Encrypted SMS (SMSecure / Silence v3 wire-compat)** | P0 | In Progress | `WirePrefix` + 153-char multipart + X25519/AES-GCM tested (M4b) |
| Safety number / fingerprint QR verification for encrypted SMS peers | P1 | Planned | |
| Live SMS segment counter (shows 2–3 segment E2EE overhead clearly) | P1 | In Progress | `SmsSegmentCounter` GSM-7/UCS-2 tested (M4b) |
| Explicit plain-SMS warning banner & never silent downgrade from encrypted session | P0 | Planned | |
| Number blocking / spam filtering (local list) | P2 | Planned | |
| Scheduled SMS sending | P2 | Planned | |
| Encrypted MMS attachments | P2 | Planned | Text E2EE ships first in M4 |
| **Built-in Encrypted SMS (DekuSMS data-SMS wire-compat)** | P1 | In Progress | `DKv1` binary data-SMS framing + receiver + tests (M4b) |

---

## 8. RCS (`Won't (for now)`)
*Reference studied: Google Messages, AOSP `android.telephony.ims`, GSMA `RCC.71 v4.0`.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Send/receive P2P RCS messages, typing, read receipts, group chats, MLS E2EE | Won't | Won't | **No public Android SDK or `ROLE_RCS`.** `ImsRcsManager`, `RcsUceAdapter`, and `PERFORM_IMS_SINGLE_REGISTRATION` are `@SystemApi`/carrier-certified only; Google Jibe locks P2P RCS to Google-authorized clients; no open API exists as of Dec 2026. Will not wrap Google Messages or bypass attestation. See `docs/research/rcs.md`. |

---

## 9. Mumble (`:protocol:mumble`)
*References studied: Mumla / Humla, Mumble Desktop.*

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| TLS TCP control channel (`Mumble.proto`, 6-byte framing) + TOFU server cert pin | P0 | In Progress | `MumbleWireCodec` + `MumbleSession` wired & tested (M4b) |
| X.509 client certificate generation (in-app), PKCS#12 import/export (SAF), password auth | P0 | Planned | Reuses BouncyCastle |
| Mumble `< 1.5` legacy varint UDP **and** `>= 1.5` `MumbleUDP.proto` + `OCB2-AES128` + TCP tunnel fallback | P0 | In Progress | Varint + `MumbleOcb2Aes128` round-trip tested (M4b) |
| Opus 48 kHz encode/decode via `Concentus 1.0.2` (zero NDK) | P0 | In Progress | `ConcentusOpusCodec` 48 kHz round-trip tested (M4b) |
| Nested channel tree, join/switch channels, user list, talking indicators | P0 | Planned | |
| Channel & direct user text chat | P0 | Planned | Integrated into inbox/timeline |
| Push-to-Talk (PTT) & Voice Activity Detection (VAD) + mute/deafen | P0 | Planned | Hardware AEC/NS when available |
| Active-voice `microphone` foreground service + notification mute/disconnect | P0 | Planned | |
| Local mute/deafen, server ACL indicators, priority speaker | P1 | Planned | |
| Basic positional audio XYZ transmit & stereo L/R panning | P2 | Planned | |
| Game-process memory hooks for automatic positional audio | Won't | Won't | Desktop-only feature; forbidden/infeasible under Android app sandboxing |
