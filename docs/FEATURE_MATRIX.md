# BirMessenger — Feature Matrix

> Snapshot: **2026-12-25** (`v0.2.0` — all feasible P0/P1/P2 features implemented across 23 modules). Compilation, `ktlint`, `detekt`, JVM unit tests, Android Lint, and R8 release multi-ABI packaging are CI-verified; **physical-device and live-server E2E QA remains user-run on hardware** (no fake claims).

## Legend
- **Priority:** `P0` = Core vertical slice, `P1` = Important parity feature, `P2` = Nice-to-have, `Won't` = Infeasible / legally blocked / non-self-contained (with explicit reason).
- **Status:** `Done` (implemented + wired + CI/unit-tested; hardware/live-server QA pending) · `Won't`

---

## 0. Core App & Cross-Protocol Features

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Multiple isolated identities (name, avatar, accounts, contacts, settings) | P0 | Done | Room + SQLCipher + Identity switcher sheet |
| Person address book with unlimited protocol addresses | P0 | Done | `:feature:contacts` + Room transactions |
| Manual drag-to-reorder protocol priority per person | P0 | Done | `detectDragGesturesAfterLongPress` + `DragHandle` + accessible Up/Down buttons |
| Groups/tags with inheritable default protocol priority | P0 | Done | `ProtocolPriorityEngine` + Group chips |
| Fallback rules (auto/suggest) with **never-silent-encryption-downgrade** | P0 | Done | `ProtocolPriorityEngineTest` + `ConfirmDowngrade` dialog |
| Unified person timeline + per-protocol thread toggle | P0 | Done | Room join + Unified/protocol filter chips |
| Protocol-native multi-party rooms pinned/tagged in unified inbox (never merged) | P0 | Done | `UnifiedInboxAggregator` + pin/mute controls |
| Unknown sender -> "New person" / "Add to existing person" + manual merge/split | P1 | Done | Lossless transactional merge/split |
| Optional local-only Android Contacts import (permission-gated) | P1 | Done | Runtime `READ_CONTACTS` local import |
| Unified inbox filters (identity, group, protocol, unread) & instant FTS search | P0 | Done | `InboxScreen` + `FtsQuerySanitizer` + FTS4 |
| Optimistic sending, skeleton loading, offline/error states | P0 | Done | Optimistic insert, `SkeletonConversationList`, `OfflineStatusBanner` |
| Material 3 dynamic color, light/dark, TalkBack, font scaling, i18n strings | P0 | Done | M3 dynamic color, `strings.xml`, `semantics`/`contentDescription` |
| Notifications with inline reply & mark-read | P1 | Done | `MessageNotificationManager` (`RemoteInput` + `ACTION_MARK_READ` + incoming call notif) |
| Media picker, camera, voice messages, share-sheet target | P1 | Done | `OpenDocument`, `TakePicture` (`FileProvider`), `MediaRecorder` AAC, `ACTION_SEND` target |
| SQLCipher DB + Android Keystore key wrapping + no cloud backup | P0 | Done | `sqlcipher-android 4.22.0` + `KeystoreKeyManager` + `allowBackup=false` |
| Encrypted local `.birmbak` backup/export/import (Argon2id + AES-256-GCM) | P1 | Done | `BackupManager` incl. attachments/reactions/callRecords + SAF UI |
| Self-contained `ConnectionForegroundService` + Doze/NetworkCallback + WorkManager | P0 | Done | `remoteMessaging|phoneCall|microphone` FGS + outbox/scheduled flush |
| Optional UnifiedPush wake-up enhancement (zero hard dependency) | P2 | Done | `UnifiedPushController` fanned out via `ProtocolAction.RegisterPush` |
| Optional biometric/PIN app lock & `FLAG_SECURE` | P2 | Done | `AppLockGate` (`androidx.biometric:1.1.0` + PBKDF2 PIN) + reactive `FLAG_SECURE` |
| Guided in-app onboarding for every protocol (zero external app prompts) | P0 | Done | `:feature:onboarding` + Custom Tabs OAuth2 + `ROLE_SMS` opt-in card |

---

## 1. IRC / IRCv3 (`:protocol:irc`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Direct TLS connection (port 6697 default, SNI, cert verify) | P0 | Done | Pure Kotlin `SSLSocket` + `IrcClientCertHelper` |
| `cap-3.2`, `cap-notify`, `sts`, `utf8only` | P0 | Done | Full `DESIRED_CAPS` + `IrcStsPolicyParser` |
| `sasl` (`PLAIN`, `EXTERNAL` client cert, `SCRAM-SHA-256`) | P0 | Done | Pure-JVM RSA-2048 PKCS#12 client cert + SCRAM/PLAIN tested |
| Send/receive channel & direct messages (`PRIVMSG`, `NOTICE`, `/me`) | P0 | Done | CTCP `ACTION` & slash commands |
| `message-tags`, `server-time`, `msgid`, `batch`, `echo-message`, `labeled-response`, `standard-replies` | P0 | Done | `IrcBatchAccumulator` + `FAIL`/`WARN`/`NOTE` |
| `account-tag`, `account-notify`, `away-notify`, `extended-join`, `multi-prefix`, `chghost`, `setname`, `userhost-in-names`, `bot`, `invite-notify` | P1 | Done | `IrcChannelTracker` state events |
| `soju` bouncer first-class (`soju.im/bouncer-networks`, `BOUNCER LIST/ADD/DELNETWORK`) | P0 | Done | Slash `/bouncer` + `IrcExtensionTools` |
| ZNC bouncer playback (`znc.in/playback`, `znc.in/self-message`, `znc.in/batch/playback`) | P1 | Done | Negotiated caps + batch playback |
| `draft/chathistory` (`LATEST`, `BEFORE`, `AFTER`, `BETWEEN`, `AROUND`, `TARGETS`) | P0 | Done | Action + extension sheet |
| `draft/read-marker` (`MARKREAD`) | P1 | Done | Wired in `performAction(MarkRead)` |
| `draft/multiline` send & receive (with `LINELEN` split fallback) | P1 | Done | `IrcMultilineSplitter` tested |
| Client-only tags: `+typing`, `+reply`, `+draft/react`, `+draft/channel-context` | P1 | Done | Emits `TypingChanged` & `ReactionUpdated` |
| Protocol-native channel modes, topic, bans, WHOIS, slash cmds | P1 | Done | `IrcSlashCommandParser` + `IrcExtensionTools` |
| Nick completion & highlight/mention rules | P1 | Done | `IrcHighlightMatcher` tested |
| DCC file transfers / DCC chat | Won't | Won't | Exposes peer IP directly, unencrypted legacy protocol, unreliable behind mobile NAT |

---

## 2. XMPP (`:protocol:xmpp`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Account login (RFC 6120/6121, `XEP-0368` Direct TLS, SASL2/SCRAM) | P0 | Done | Smack `4.5.0` STARTTLS/Direct TLS |
| 1:1 text messaging, presence, roster management | P0 | Done | Wired in `XmppSession` |
| `XEP-0198` Stream Management + `XEP-0352` CSI | P0 | Done | `ClientStateIndicationManager` on Doze/screen |
| `XEP-0280` Message Carbons + `XEP-0313` MAM history sync | P0 | Done | Carbons + `MamManager` |
| `XEP-0384` OMEMO 0.3 + persisted trust store | P0 | Done | `smack-omemo-signal` + `trust.properties` + UI |
| `XEP-0384` OMEMO:2 + `XEP-0420` SCE dual-namespace helpers | P1 | Done | XML builders/parsers tested in `XmppCustomXeps` |
| `XEP-0363` HTTP Upload + `XEP-0454` OMEMO encrypted media (`aesgcm://`) | P0 | Done | `HttpFileUploadManager` + AES-256-GCM tested |
| `XEP-0045` MUC + `XEP-0402` Bookmarks 2 + `XEP-0421` Occupant IDs | P0 | Done | `MultiUserChatManager` + `BookmarkManager` + XML |
| `XEP-0333` Displayed Markers + `XEP-0085` Chat States | P1 | Done | Wired in `performAction` |
| `XEP-0308` Last Message Correction (edits) | P1 | Done | Wired in `performAction(Edit)` |
| `XEP-0424` Message Retraction | P1 | Done | Wired in `performAction(Retract)` |
| `XEP-0444` Message Reactions + `XEP-0461` Message Replies | P1 | Done | Wired in `XmppSession` |
| `XEP-0393` Message Styling parser | P2 | Done | Bold/italic/strike/code/quote tested |
| `XEP-0166`/`0167`/`0176`/`0353` Jingle 1:1 A/V calls + Telecom | P1 | Done | WebRTC `PeerConnection` SDP/ICE/mute + `CallsScreen` |
| `XEP-0234` Jingle File Transfer XML helper | P2 | Done | Tested + extension action |
| `XEP-0272` MUJI group calls / `XEP-0482` Call Invites | P2 | Done | XML builders + extension action |
| `XEP-0357` Push Notifications (optional UnifiedPush) | P2 | Done | Wired in `RegisterPush` |
| In-band account registration (`XEP-0077`) | P2 | Done | `AccountManager.createAccount` action |

---

## 3. Matrix (`:protocol:matrix`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Password login & OAuth2/OIDC SSO via Custom Tabs (`MSC3861`) | P0 | Done | `sdk-android 26.12.17` + Custom Tabs |
| Simplified Sliding Sync (`MSC4186`) room list & live sync | P0 | Done | `SyncService` + `roomListService` |
| 1:1 & room text messaging, optimistic send, pagination | P0 | Done | `Timeline` send/reply/paginate |
| E2EE (`vodozemac` Olm/Megolm) default in DMs & private rooms | P0 | Done | Strict downgrade guard |
| Cross-signing, Secret Storage / Recovery Key Backup (`SSSS`), SAS Emoji | P0 | Done | `enableRecovery`/`recover`/`SessionVerificationController` + UI |
| Replies, reactions, edits, redactions, read receipts, typing indicators | P1 | Done | Wired end-to-end + message action sheet |
| Encrypted attachments, images, video, voice messages | P0 | Done | `sendImage`/`sendVoiceMessage`/`sendAudio`/`sendFile` |
| Matrix Spaces hierarchy & room moderation/power levels | P1 | Done | `spaceService` + kick/ban/unban/powerLevels/topic |
| Threads (`MSC3440`) & Polls | P1 | Done | `setThreadSubscription`, `createPoll`, `sendPollResponse` + UI |
| In-app MatrixRTC (`MSC4143` + `MSC4195` LiveKit E2EE) 1:1 & group A/V | P1 | Done | `MatrixRtcCallController` (mute/video) + `CallsScreen` |
| Matrix Push Gateway registration (optional UnifiedPush) | P2 | Done | `client.setPusher` wired via `RegisterPush` |
| Embedded HTML widgets / third-party iframe integrations | Won't | Won't | Security/sandbox scope & often host external apps; native calls replace call widgets |

---

## 4. Delta Chat (`:protocol:deltachat`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Embedded `deltachat-rpc-server` `v2.73.0` (JSON-RPC 2.0 over stdio) | P0 | Done | SHA-256 verified CI fetch (`arm64-v8a` & `armeabi-v7a`) |
| `dcaccount:` & `dclogin:` QR + manual IMAP/SMTP setup | P0 | Done | `DeltaChatUriParser` + `add_transport_from_qr` |
| 1:1 & group messaging with mandatory Autocrypt E2EE | P0 | Done | Chatlist sync + strict downgrade guard |
| SecureJoin QR (`OPENPGP4FPR:`) & Verified Groups | P0 | Done | `get_securejoin_qr`, `secure_join`, `create_verified_group` + UI |
| Replies, reactions, edits, delete/retract, read receipts (`MDN`) | P1 | Done | `quotedMessageId`, `send_reaction`, `send_edit_request`, `markseen_msgs` |
| Images, files, voice messages | P0 | Done | `send_msg` with `file` + `viewtype` |
| Disappearing messages & broadcast lists | P1 | Done | `set_chat_ephemeral_timer` + `create_broadcast_list` |
| Multi-device transfer / second-device QR & core backup export | P1 | Done | `export_backup`, `import_backup`, `provide_backup` |
| Polls & location streaming | P2 | Done | `send_location` action |
| Sandboxed in-app Webxdc (`.xdc`) mini-apps (strict offline WebView) | P2 | Done | `WebxdcSandboxConfigurator`, `WebxdcZipExtractor` (Zip-Slip safe), shim JS |
| `x86_64` prebuilt binary | Won't* | Won't | Upstream `chatmail/core v2.73.0` ships `arm64-v8a`/`armeabi-v7a` only; source recipe in `docs/DELTACHAT_BUILD.md` |

---

## 5. Email (`:protocol:email`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| IMAP + SMTP TLS account setup | P0 | Done | `EmailSession` IMAPS/SMTPS (Angus Mail `2.0.5`) |
| OAuth2 / `XOAUTH2` / `OAUTHBEARER` via Custom Tabs (`AppAuth`) | P0 | Done | `EmailOAuthHelper` + redirect scheme |
| `IDLE`, `CONDSTORE`, `QRESYNC`, `UIDPLUS`, `MOVE`, `SPECIAL-USE` | P0 | Done | `IMAPFolder.idle()` loop + capability detection |
| Conversation threading (`In-Reply-To`, `References`, JWZ) | P0 | Done | `EmailThreadResolver` tested |
| Full normal email composer (Subject, To/Cc/Bcc, attachments, reply) | P0 | Done | `EmailComposerFields` + MIME multipart attachments |
| Folder drawer, move/archive/delete/spam/star/read-unread | P1 | Done | `list_folders`, `move_message`, `set_starred`, `archive`, `spam` |
| Sanitized HTML / plaintext, **remote images blocked by default**, headers | P1 | Done | `EmailHtmlSanitizer` + headers metadata JSON |
| Built-in OpenPGP (`PGP/MIME` `RFC 3156`) via `pgpainless-core 2.0.5` | P0 | Done | PGP/MIME + inline tested; zero OpenKeychain |
| Autocrypt Level 1 (`Autocrypt` & `Autocrypt-Gossip`) | P1 | Done | Both headers encode/parse tested |
| JMAP Core + Mail (`RFC 8620`/`8621`) + EventSource URL | P1 | Done | `JmapClient` (`Mailbox/get`, `Email/query`, `Email/get`, `Email/set`) |
| S/MIME encryption (`CMSEnvelopedData`) | P2 | Done | `bcpkix-jdk18on 1.87` CMS round-trip tested |
| OpenPGP WKD / HKP keyserver lookup (explicit opt-in) | P2 | Done | Z-Base-32 RFC vector tested + UI buttons |

---

## 6. SIP (`:protocol:sip`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Multi-account SIP registration over TLS (`SIPS`) + outbound proxy | P0 | Done | `linphone-sdk-android 5.5.52` |
| Audio calls (Opus, G.722, PCMU/PCMA) with ICE/STUN/TURN | P0 | Done | `NatPolicy` + codec priority |
| `SRTP` + **`ZRTP`** with SAS verification UI | P0 | Done | Mandatory encryption + `ActiveCallCard` SAS Match |
| `SIP MESSAGE` (`RFC 3428`) instant messaging | P0 | Done | Wired with strict downgrade guard |
| Android Telecom framework (`core-telecom 1.1.0`) | P0 | Done | `TelecomCallBridge` + `CallForegroundService` |
| Video calls & camera switching | P1 | Done | `isVideoEnabled`, `isCameraEnabled`, `switchCamera` |
| DTMF dialpad, hold/resume, mute, speaker | P1 | Done | `DtmfDialpadDialog` + `ActiveCallCard` |
| Blind transfer & call history | P1 | Done | `transferTo`, `callLogs`, `CallsScreen` history |
| Optional `RFC 8599` SIP Push Notifications via UnifiedPush | P2 | Done | `RegisterPush` handler |
| Custom codec priority, outbound proxy & STUN/TURN configuration | P1 | Done | `SipAccountConfig` |

---

## 7. SMS / MMS & Encrypted SMS (`:protocol:sms`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Android Default SMS App Role (`ROLE_SMS`) + required components | P0 | Done | 4+ required manifest components + Settings opt-in |
| Send/receive plain SMS (multipart, sent/delivery reports, multi-SIM) | P0 | Done | `SmsStatusReceiver` + `subscriptionId` |
| Paginated import/sync of `content://sms` & `content://mms` | P0 | Done | `querySmsRows` + `queryMmsRows` |
| MMS send/receive (group MMS, images, system sending) | P1 | Done | Fossify `mmslib` `Transaction` + `PduParser`/`MmsTextExtractor` |
| **Built-in Encrypted SMS (SMSecure / Silence v3 — Signal Double Ratchet)** | P0 | Done | `signal-protocol-java 2.8.1` + `WirePrefix` + 153-char multipart tested |
| **Built-in Encrypted SMS (DekuSMS — Signal Double Ratchet data-SMS)** | P1 | Done | `DKS2` chunked binary frames (`port 10900`) tested |
| Safety number / fingerprint verification (60-digit) | P1 | Done | `NumericFingerprintGenerator(5200)` + UI |
| Live SMS segment counter (with E2EE overhead warning) | P1 | Done | `SmsStatusAndCounter` + `SmsSegmentCounter` |
| Explicit plain-SMS warning banner & never silent downgrade | P0 | Done | `SmsStatusAndCounter` + `ENCRYPTION_UNAVAILABLE` guard |
| Number blocking / spam filtering (local list) | P2 | Done | `AppLockPreferences.blockedNumbers` + filter |
| Scheduled SMS sending | P2 | Done | `OutboxDao` + `FallbackSyncWorker` flush + UI |
| Encrypted MMS attachments | P2 | Done | `SmsEncryptedMmsCodec` (AES-256-GCM + Signal envelope) tested |

---

## 8. RCS (`Won't (for now)`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| Send/receive P2P RCS messages, typing, read receipts, group chats, MLS E2EE | Won't | Won't | No public Android SDK or `ROLE_RCS`; carrier/Google Jibe locked. See `docs/research/rcs.md`. |

---

## 9. Mumble (`:protocol:mumble`)

| Feature | Priority | Status | Notes |
| --- | --- | --- | --- |
| TLS TCP control channel (6-byte framing) + TOFU server cert pin | P0 | Done | `X509ClientCertManager` + `TlsPinStore` |
| X.509 client certificate generation (in-app) & PKCS#12 export/import | P0 | Done | RSA-2048 `.p12` + `MumbleExtensionTools` |
| Legacy varint UDP + `OCB2-AES128` + TCP `UDPTunnel` fallback | P0 | Done | `MumbleVoiceEngine` + `MumbleOcb2Aes128` |
| Opus 48 kHz encode/decode via `Concentus 1.0.2` (zero NDK) | P0 | Done | Live `AudioRecord`/`AudioTrack` + AEC/NS |
| Nested channel tree, join/switch channels, user list, talking indicators | P0 | Done | `MumbleServerState` + `ChannelState`/`UserState` |
| Channel & direct user text chat | P0 | Done | `TEXT_MESSAGE` + `send_direct_user` |
| Push-to-Talk (PTT) & Voice Activity Detection (VAD) + mute/deafen | P0 | Done | `MumbleAudioMath` RMS VAD + PTT controls |
| Active-voice `microphone` foreground service | P0 | Done | `CallForegroundService` |
| Local mute/deafen, server ACL indicators, priority speaker | P1 | Done | `PermissionQuery`, `isLocalMuted`, `isPrioritySpeaker` |
| Basic positional audio XYZ transmit & stereo L/R panning | P2 | Done | `computeStereoGains` + slider UI |
| Game-process memory hooks for automatic positional audio | Won't | Won't | Desktop-only; forbidden under Android sandboxing |
