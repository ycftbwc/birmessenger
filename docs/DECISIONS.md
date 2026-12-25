# BirMessenger — Architecture & Product Decisions (ADRs)

> Snapshot: **2026-12-25**. All Step 2.6 decisions are **LOCKED** by user approval.

## ADR-001: Late-2026 Android Toolchain & Koin DI
- **Status:** Accepted (verified 2026-12-25; `minSdk = 26`, `compileSdk = 37.2`, `targetSdk = 36`).
- **Decision:** AGP `9.5.3` (built-in Kotlin; no `org.jetbrains.kotlin.android` on Android modules), Gradle `9.6.0`, Kotlin `2.4.21`, KSP `2.3.16` (Room only), Compose BOM `2026.12.00` (M3 `1.5.0`), Room `2.8.5`, SQLCipher `4.22.0`, Koin BOM `4.2.2`, WorkManager `2.12.0`, `core-telecom 1.1.0`, `ktlint-gradle 15.0.1`, `detekt 1.23.8`.
- **Why:** Koin removes annotation processing from every module except `:core:database` and makes `:protocol:*` plugin discovery (`getAll<ProtocolPlugin>()`) trivial and fast on GitHub Actions. `DatabaseDriverFactory` abstracts SQLCipher so Robolectric/JVM unit tests never crash with `UnsatisfiedLinkError`.

## ADR-002: Non-Destructive Person Aggregation
- **Status:** Accepted.
- **Decision:** Keep all `Conversation` and `Message` rows strictly protocol-native (`accountId`, `protocol`, `nativeConversationId`). Unify 1:1 conversations at read time via nullable `Conversation.linkedPersonId`. Never merge multi-party rooms/groups/channels across protocols.
- **Why:** Preserves 100% of protocol history, enables lossless manual merge/split, and allows instant toggling between the unified Person timeline and per-protocol threads.

## ADR-003: Self-Contained Background Connectivity (No GMS / FCM)
- **Status:** Accepted.
- **Decision:** Ship a single unified `ConnectionForegroundService` (`remoteMessaging` / `phoneCall` / `microphone` types) with `NetworkCallback`, Doze/screen-aware adaptive keepalives, and `WorkManager` fallbacks. Offer `UnifiedPush` (`3.3.6`) strictly as an optional enhancement.
- **Why:** Guarantees out-of-the-box reliability on de-Googled / F-Droid devices with zero companion app or FCM requirement.

## ADR-004: Native Libraries, ABI Splits & APK Size Tradeoff
- **Status:** Accepted (user decision 2026-12-25).
- **Measured facts (2026-12-25):**
  - Universal 4-ABI APK: **~160–200 MB** (`matrix-rust-sdk` `90.11 MB` + `linphone-sdk` `53.96 MB` + `deltachat-rpc-server` `~35 MB` + `stream-webrtc-android` `19.65 MB` + `sqlcipher-android` `3.93 MB`).
  - Per-ABI `arm64-v8a` split APK: **~45–60 MB**.
  - Pure JVM protocols (IRC, Email/OpenPGP/JMAP, SMS/MMS/SMSecure, Mumble/Concentus) add **0 B native code**.
  - XMPP Jingle and MatrixRTC (`livekit-android`) **share** the single `stream-webrtc-android` binary.
- **Decision:** Dev CI builds **`arm64-v8a` only** (`-PabiMode=arm64`, default) for maximum CI speed. Release builds (`-PabiMode=release` on `v*` tags or manual `release_build` dispatch) emit per-ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) **plus** a universal APK. `dependenciesInfo` disabled for F-Droid reproducibility.

## ADR-005: Separate Delta Chat & Email Modules
- **Status:** Accepted.
- **Decision:** Keep `:protocol:deltachat` (`chatmail/core` `deltachat-rpc-server` `v2.73.0` JSON-RPC 2.0) completely separate from `:protocol:email` (`angus-mail` + `jmap-client` + `pgpainless-core`).
- **Why:** `chatmail/core` owns its own SQLite DB, `DeltaChat` folder, and Autocrypt keystore; merging the two modules over the same IMAP mailbox risks flag collisions and corrupted E2EE state. Users can still link both addresses to the same `Person`.

## ADR-006: Dual Encrypted SMS Wire Formats (SMSecure v3 + DekuSMS)
- **Status:** Accepted (user decision 2026-12-25).
- **Decision:** Support **both** encrypted SMS formats natively inside `:protocol:sms`:
  1. **SMSecure / Silence v3** (default): GSM-7 Base64 text SMS with 4-char SHA-1×1000 `WirePrefix` (`?TSK`/`?TSM`/`?TSP`/`?TSE`/`?TSX`), 153-char app-level multipart framing, and Double Ratchet. Interoperates with F-Droid **SMSecure `v1.5.2`** and legacy **Silence**.
  2. **DekuSMS**: X25519 Diffie-Hellman handshake + Double Ratchet over `DATA_SMS_RECEIVED` / `SmsManager.sendDataMessage` binary data SMS.
- **Why:** User explicitly requested both formats. Per-contact selectable encryption format + incoming auto-detection. UI surfaces carrier caveats for DekuSMS binary data SMS and segment-cost counts for SMSecure v3; plain-SMS fallback never happens silently.

## ADR-007: Descope RCS as `Won't (for now)`
- **Status:** Accepted (confirmed via research 2026-12-25).
- **Decision:** Do NOT implement RCS and do NOT wrap Google Messages or bypass carrier/Play Integrity attestation.
- **Why:** Android exposes no public P2P RCS SDK or `ROLE_RCS`; `ImsRcsManager` / `RcsUceAdapter` / `PERFORM_IMS_SINGLE_REGISTRATION` are system/carrier-certified only, and Google Jibe restricts access to Google-authorized clients. Plugin architecture allows adding `:protocol:rcs` later if an open legal API appears.

## ADR-008: Custom Pure-Kotlin IRCv3 & Mumble 1.4/1.5 Engines
- **Status:** Accepted.
- **Decision:** Build lean, coroutine-native, unit-tested Kotlin engines for `:protocol:irc` (zero Netty, full IRCv3 drafts + `soju`/`ZNC`) and `:protocol:mumble` (Mumble 1.4 + 1.5 protobuf UDP + `OCB2-AES128` + `Concentus 1.0.2` pure-Java Opus, zero NDK).
- **Why:** Existing Java/Android libraries are stale (`PircBotX`), lack key modern extensions (`KICL` lacks `chathistory`/`multiline`/`soju`), or require complex legacy NDK/AIDL builds (`Humla` lacks Mumble 1.5 UDP and Maven artifacts).

## Locked User Decisions (2026-12-25)
1. **License:** `GPL-3.0-or-later` (unlocks Linphone SDK `5.5.52`, `smack-omemo-signal`, SMSecure v3 & DekuSMS compatibility, with Apache-2.0 `livekit-android` for MatrixRTC to avoid AGPL).
2. **SDK Levels:** `minSdk = 26` (Android 8.0), `compileSdk = 37.2`, `targetSdk = 36`.
3. **Repo, App ID & Branding:** Public repository `https://github.com/ycftbwc/birmessenger`, applicationId `com.birmessenger.app`, display name `BirMessenger`.
4. **ABI Splits & CI Speed:** Dev CI builds `arm64-v8a` only (`-PabiMode=arm64`). Releases (`-PabiMode=release`) build per-ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) **plus** a universal APK.
5. **Delta Chat Native Binary:** Fast CI downloads & SHA-256 verifies official reproducible MPL-2.0 `chatmail/core v2.73.0` Android binaries (`arm64-v8a`: `eaec507ee420d80f9fb71519964d1091b1ee336aa3a5a4274a4895f23f347b31`, `armeabi-v7a`: `2a8925679904599bbc7bc6f46c202bad0a1b6cc3fcf6c7e165cfba9fdea8b7f1`), cached in Actions; source-build script documented for F-Droid.
6. **Release Signing:** GitHub Actions secrets (`SIGNING_KEYSTORE_BASE64`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`) when set, falling back to an ephemeral anonymous keystore during autonomous dev so CI always emits signed APKs.
7. **Protocol Rollout & Scope:** M3 = Matrix + XMPP; M4 = IRC -> Delta Chat -> Email -> SMS/MMS (SMSecure v3 + DekuSMS) -> SIP -> Mumble; RCS = `Won't (for now)`.
