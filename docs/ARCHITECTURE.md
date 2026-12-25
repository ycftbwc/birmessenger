# BirMessenger — Architecture

> Snapshot: **2026-12-25**. Companion docs: [`FEATURE_MATRIX.md`](./FEATURE_MATRIX.md), [`DECISIONS.md`](./DECISIONS.md), and [`research/`](./research/).

## 1. System Overview & Core Principles

BirMessenger is a **100% self-contained, local-first, zero-backend** native Android messenger that unifies open communication protocols inside a single app organized around **Identities** and user-curated **People**.

Non-negotiable invariants:
1. **Zero external app dependencies:** Every protocol client, crypto implementation, call stack, and background-connection manager ships inside the APK. Only Android system components (Custom Tabs for OAuth2/SSO, file picker, camera, share sheet, contacts import, Telecom framework, `ROLE_SMS`) are used.
2. **Zero BirMessenger backend & zero telemetry:** No app-level user IDs, no discovery servers, no analytics, no Google Play Services, and no FCM requirement. F-Droid compatible.
3. **Isolation by default:** Each `Identity` (e.g., *Work*, *Friends*, *Family*) owns isolated accounts, contacts, groups, settings, and conversations.
4. **Non-destructive aggregation:** Unified person timelines are read-time views over protocol-native conversations; protocol-specific history, rooms, threads, and metadata are never destructively merged or discarded.
5. **Never silently downgrade encryption:** Security level ordering is strictly enforced (`E2EE_VERIFIED > E2EE_UNVERIFIED > TRANSPORT_TLS > PLAINTEXT`). Fallback or user override that lowers encryption requires explicit user confirmation with a clear banner.

---

## 2. Verified Late-2026 Android Toolchain & Version Catalog

All versions below were verified directly against Maven Central, Google Maven, Belledonne Maven, and upstream repositories on **2026-12-25**:

| Component | Coordinate / Value | Verified Version | Notes |
| --- | --- | --- | --- |
| AGP | `com.android.application` / `com.android.library` | `9.5.3` | Built-in Kotlin enabled by default — **do NOT apply `org.jetbrains.kotlin.android` to Android modules** |
| Gradle | Wrapper distribution | `9.6.0` | Minimum required by AGP 9.5 |
| JDK | Toolchain | `17` (or `21`) | Required by AGP 9.5 |
| Kotlin | `org.jetbrains.kotlin:kotlin-gradle-plugin` | `2.4.21` | Lifted above AGP embedded KGP `2.2.10` via root classpath; matches `element-x-android` `v26.12.0` & KSP window `2.3.20–2.4.x` |
| KSP | `com.google.devtools.ksp` | `2.3.16` | Isolated strictly to `:core:database` (Room) |
| SDK Levels | `compileSdk` / `targetSdk` / `minSdk` | `37.2` / `36` / `26` | Locked `2026-12-25` (`minSdk = 26` required by Smack `4.5.0` & `core-telecom 1.1.0`) |
| Compose BOM | `androidx.compose:compose-bom` | `2026.12.00` | Material 3 `1.5.0` |
| Navigation Compose | `androidx.navigation:navigation-compose` | `2.10.2` | Type-safe Kotlin routes |
| Coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-*` | `1.11.0` | Core, Android, Test |
| OkHttp BOM | `com.squareup.okhttp3:okhttp-bom` | `5.5.1` | Shared HTTP/WebSocket stack |
| Room | `androidx.room:room-*` | `2.8.5` | Plus Room FTS4/FTS5 for instant local search |
| SQLCipher | `net.zetetic:sqlcipher-android` | `4.22.0` | BSD-3-Clause, `3.93 MB` 4-ABI AAR |
| DI (Koin) | `io.insert-koin:koin-bom` | `4.2.2` | Apache-2.0; zero KSP/kapt/bytecode plugin needed |
| WorkManager | `androidx.work:work-runtime-ktx` | `2.12.0` | Periodic/constrained fallback sync |
| Core Telecom | `androidx.core:core-telecom` | `1.1.0` | Native call integration for Jingle/MatrixRTC/SIP |
| Custom Tabs | `androidx.browser:browser` | `1.10.0` | OAuth2/OIDC SSO via system browser |
| AppAuth | `net.openid:appauth` | `0.11.1` | Apache-2.0 PKCE OAuth2 |
| UnifiedPush | `org.unifiedpush.android:connector` | `3.3.6` | Apache-2.0; strictly optional wake-up enhancer |
| ktlint | `org.jlleitschuh.gradle.ktlint` | `15.0.1` | `ktlint 1.8.0` |
| detekt | `io.gitlab.arturbosch.detekt` | `1.23.8` | Stable (`dev.detekt 2.0.0-alpha.8` deferred until stable) |

**SQLCipher + Robolectric pitfall:** `net.zetetic:sqlcipher-android` throws `UnsatisfiedLinkError` under JVM/Robolectric unit tests. `:core:database` exposes a `DatabaseDriverFactory` seam so unit tests use an unencrypted in-memory SQLite/Robolectric factory while production wires Android Keystore + SQLCipher `SupportOpenHelperFactory`.

---

## 3. Multi-Module Gradle Topology

Strict unidirectional dependency graph so every protocol module is a hot-swappable plugin and can be added or removed without touching core logic or sibling protocols:

```text
birmessenger/
├── app/                         # Application shell, Koin graph assembly, Application/MainActivity, Manifest (ROLE_SMS, FGS, Telecom)
├── core/
│   ├── model/                   # Pure Kotlin domain models, IDs, enums, SecurityLevel (zero Android deps)
│   ├── common/                  # Result types, Dispatchers, logging (secret-redacting), clock, validation
│   ├── security/                # Android Keystore key wrapping, Argon2id/AES-256-GCM backup crypto, TLS pin store
│   ├── database/                # Room 2.8.5 + SQLCipher 4.22.0 + FTS, DAOs, migrations, DatabaseDriverFactory seam (only KSP module)
│   ├── domain/                  # Pure Kotlin use cases: Person/Group aggregation, Priority/Fallback engine, Identity isolation
│   ├── protocol-api/            # Plugin SPI: ProtocolPlugin, ProtocolSession, ProtocolCapabilities, ProtocolEvent, ProtocolExtension
│   ├── service/                 # ConnectionForegroundService, ConnectionCoordinator, Doze/NetworkCallback, WorkManager, UnifiedPush
│   ├── telecom/                 # androidx.core:core-telecom 1.1.0 wrapper shared by XMPP Jingle, MatrixRTC, and SIP
│   ├── designsystem/            # Material 3 dynamic theme, typography, spacing, icons, badges, skeleton loaders, shared components
│   └── data/                    # Repositories, preferences, media cache, encrypted .birmbak exporter/importer
├── feature/
│   ├── onboarding/              # Guided in-app identity & per-protocol account setup wizards (no "install X" steps)
│   ├── inbox/                   # Unified inbox, filters (identity/group/protocol), pins, FTS search
│   ├── conversation/            # Unified Person timeline + per-protocol toggle, optimistic send, reactions, replies, voice notes, extensions drawer
│   ├── contacts/                # People, drag-to-reorder protocol priority, Groups/tags, merge/split, Android Contacts import
│   ├── calls/                   # Shared in-app A/V call screen, DTMF keypad, ZRTP/SAS display, Mumble PTT/channel overlay
│   └── settings/                # Identities, accounts, security/keys, notifications, battery/connectivity, encrypted backup/restore
└── protocol/
    ├── fake/                    # Deterministic in-memory test/UI protocol provider (M2 inbox & priority tests)
    ├── matrix/                  # matrix-rust-sdk 2026.12.22 + LiveKit 2.32.0 (or element-call if AGPL)
    ├── xmpp/                    # Smack 4.5.0 + OMEMO + custom XEPs + stream-webrtc-android 1.3.10 (Jingle/MUJI)
    ├── irc/                     # Custom Kotlin coroutines IRCv3 + soju/ZNC bouncer engine (zero Netty)
    ├── deltachat/               # chatmail/core deltachat-rpc-server v2.73.0 (JSON-RPC 2.0 over stdio) + offline Webxdc sandbox
    ├── email/                   # Angus Mail 2.0.5 + JMAP 0.9.0 + AppAuth 0.11.1 + PGPainless 2.0.5 (Autocrypt/OpenPGP)
    ├── sms/                     # Default ROLE_SMS + Fossify mmslib + SMSecure/Silence v3 encrypted SMS codec
    ├── sip/                     # Linphone SDK 5.5.52 (or NDK baresip if permissive license) + Telecom bridge
    └── mumble/                  # Pure Kotlin Mumble 1.4/1.5 + Concentus 1.0.2 Opus + BouncyCastle X.509 certs
```

**Dependency rules:**
- `:protocol:*` depends ONLY on `:core:model`, `:core:common`, `:core:protocol-api`, `:core:security` (and `:core:telecom` for calling protocols). Never on `:feature:*` or sibling `:protocol:*` modules.
- `:feature:*` depends ONLY on `:core:model`, `:core:common`, `:core:domain`, `:core:designsystem`, `:core:protocol-api` (for rendering typed extension actions).
- Only `:app` depends on all enabled `:protocol:*` modules to wire their Koin modules into `startKoin`. Removing a protocol is literally removing one Gradle dependency + one Koin module line.

---

## 4. Layered Architecture & Dependency Injection (Koin 4.2.2)

```text
Compose UI (Screens, Stateless)
   │  dispatches UiIntent / observes StateFlow<UiState> & Flow<UiEffect>
ViewModel (per screen, Koin viewModelOf)
   │  invokes pure Kotlin UseCases
Domain (:core:domain — immutable models, pure priority/fallback/aggregation rules)
   │  reads/writes via Repository interfaces
Data (:core:data, :core:database)  <──>  Protocol Layer (:core:service + :protocol:*)
```

**Why Koin `4.2.2` over Hilt `2.61`:**
- Zero annotation processing (KSP runs solely in `:core:database` for Room).
- Dynamic multi-module plugin discovery: each `:protocol:*` exposes a `val <name>ProtocolModule = module { single<ProtocolPlugin>(named("...")) { ... } bind ProtocolPlugin::class }`, and `ProtocolRegistry` simply receives `getAll<ProtocolPlugin>()`.
- Significantly faster clean CI builds on GitHub Actions runners.
- Trivial unit testing with module overrides (swap real plugins with `:protocol:fake`).

---

## 5. Domain & Room Database Schema

All tables live in a single SQLCipher-encrypted Room `2.8.5` database (per-app file `birmessenger.db`, WAL mode). Every identity-scoped table carries `identityId` with strict foreign keys and repository-level filtering so cross-identity leakage is structurally impossible.

### Core Entities
- **`Identity`**: `id`, `displayName`, `avatarUri`, `colorSeed`, `isDefault`, `settingsJson`, `createdAt`.
- **`Account`**: `id`, `identityId` (FK), `protocol` (`ProtocolType`), `label`, `address`, `serverHost`, `enabled`, `state` (`OFFLINE`/`CONNECTING`/`ONLINE`/`AUTH_ERROR`), `secretRef` (Keystore-wrapped credentials blob key), `configJson`, `createdAt`.
- **`Group`**: `id`, `identityId` (FK), `name`, `colorHex`, `iconName`, `defaultPriorityJson` (ordered list of `ProtocolType`), `sortOrder`.
- **`Person`**: `id`, `identityId` (FK), `displayName`, `avatarUri`, `notes`, `pinned`, `autoFallbackEnabled` (Boolean), `fallbackPromptEnabled` (Boolean), `createdAt`, `updatedAt`.
- **`PersonGroupCrossRef`**: `(personId, groupId)` composite PK.
- **`PersonAddress`**: `id`, `personId` (FK), `accountId` (FK), `protocol` (`ProtocolType`), `nativeAddress` (JID, MXID, email, `nick@network`, SIP URI, E.164 phone, Mumble user), `displayLabel`, `priorityOrder` (Int, lower = higher priority; `null` inherits group default), `verifiedState` (`UNKNOWN`/`UNVERIFIED`/`VERIFIED`/`CHANGED`), `lastSeenAt`.
- **`Conversation`**: `id`, `identityId` (FK), `accountId` (FK), `protocol` (`ProtocolType`), `nativeConversationId` (unique within `(accountId)`), `kind` (`DIRECT`, `GROUP`, `CHANNEL`, `SPACE`, `EMAIL_THREAD`, `MUMBLE_CHANNEL`), `linkedPersonId` (nullable FK -> `Person.id`; **ONLY** populated for `DIRECT` 1:1 chats!), `title`, `avatarUri`, `pinned`, `mutedUntil`, `unreadCount`, `lastMessageAt`, `lastMessagePreview`, `encryptionLevel` (`SecurityLevel`), `protocolMetadataJson`.
- **`Message`**: `id`, `conversationId` (FK), `accountId` (FK), `protocol` (`ProtocolType`), `nativeMessageId`, `direction` (`IN`/`OUT`), `senderAddress`, `senderDisplayName`, `bodyText`, `bodyHtml` (sanitized/optional), `replyToMessageId`, `threadRootId`, `timestampMs`, `serverTimestampMs`, `status` (`SENDING`/`SENT`/`DELIVERED`/`READ`/`FAILED`), `encryptionLevel` (`SecurityLevel`), `isEdited`, `isRetracted`, `errorCode`, `protocolExtrasJson` (IRC tags, Email Subject/To/Cc/Bcc/Message-ID, Webxdc ref, etc.).
- **`MessageFts`**: `@Fts4(contentEntity = Message::class)` virtual table indexing `bodyText` and `senderDisplayName` for instant sub-50ms local search across all identities & protocols.
- **`Attachment`**: `id`, `messageId` (FK), `kind` (`IMAGE`/`VIDEO`/`AUDIO`/`VOICE`/`FILE`/`WEBXDC`), `localUri`, `remoteRefJson`, `mimeType`, `fileName`, `sizeBytes`, `durationMs`, `thumbnailUri`, `encryptedMetaJson`.
- **`Reaction`**: `(messageId, senderAddress, emoji)` composite PK, `timestampMs`.
- **`CallRecord`**: `id`, `identityId`, `accountId`, `protocol`, `conversationId`, `linkedPersonId`, `direction`, `isVideo`, `state`, `startedAt`, `endedAt`, `securityLevel`, `sasFingerprint`.
- **`SyncCursor`**: `(accountId, scopeKey)` composite PK, `cursorValue`, `updatedAt`.
- **`PendingOutbox`**: `id`, `accountId`, `conversationId`, `localMessageId`, `payloadJson`, `attemptCount`, `nextAttemptAt`, `lastError`.

### Unified Person View (Non-Destructive Aggregation)
- Each 1:1 `Conversation` stays protocol-native with its own `nativeConversationId`, `accountId`, history, cursors, and metadata.
- Linking a `Person` simply sets `Conversation.linkedPersonId = person.id` (matching via `PersonAddress(accountId, protocol, nativeAddress)`).
- **Unified timeline query:**
  ```sql
  SELECT m.*, c.protocol AS conv_protocol, c.accountId AS conv_account_id
  FROM messages m
  INNER JOIN conversations c ON c.id = m.conversationId
  WHERE c.linkedPersonId = :personId AND c.identityId = :identityId
  ORDER BY m.timestampMs DESC, m.id DESC
  ```
- **Toggle to per-protocol view:** Filters the exact same underlying table by `c.id = :conversationId` — zero duplication, zero data loss!
- **Multi-party rooms** (`GROUP`, `CHANNEL`, `SPACE`, `MUMBLE_CHANNEL`) ALWAYS keep `linkedPersonId = NULL` and appear directly in the unified inbox with pin/tag/priority controls, never merged across protocols.
- **Manual merge/split:**
  - *Merge two people:* Reassigns `PersonAddress`, `PersonGroupCrossRef`, and `Conversation.linkedPersonId` inside one Room transaction, preserving full protocol history.
  - *Split address out of a person:* Creates a new `Person`, moves selected `PersonAddress` rows + matching `Conversation.linkedPersonId` rows inside one transaction.

### Protocol Priority & Fallback Engine
Pure Kotlin state machine in `:core:domain` (`ResolveSendTargetUseCase`):
1. If user explicitly overrode the target for this conversation or message -> use that override.
2. Otherwise compute effective ordered list of `PersonAddress` candidates for the `Person`:
   - Start with explicitly ordered `PersonAddress` rows (`priorityOrder != null`, ascending).
   - Append unordered addresses ranked by the person's highest-priority `Group.defaultPriorityJson` (breaking ties by `lastSeenAt` desc, then `SecurityLevel` desc).
3. Select the top candidate whose account is enabled and reachable.
4. **If top candidate is unavailable** (account offline, send failure, or no E2EE session possible when E2EE is required):
   - Compare top candidate's `SecurityLevel` with the next reachable candidate `next`:
     - Rank: `E2EE_VERIFIED (4) > E2EE_UNVERIFIED (3) > TRANSPORT_TLS (2) > PLAINTEXT (1)`.
   - **Security invariant:** If `next.securityLevel < preferred.securityLevel`, **NEVER auto-send silently** even if `autoFallbackEnabled == true`. Always surface an explicit downgrade confirmation prompt (e.g., *"Matrix (E2EE) failed. Send via Email (TLS only, not E2EE)?"*).
   - If `next.securityLevel >= preferred.securityLevel`:
     - If `autoFallbackEnabled == true`: switch automatically and attach a subtle inline note ("Sent via XMPP — Matrix offline").
     - Else if `fallbackPromptEnabled == true`: suggest one-tap retry via `next`.
     - Else: queue in `PendingOutbox` for retry when preferred returns online.

### Local Encrypted Backup Format (`.birmbak`)
- Binary header: magic `BRMB`, version `u16`, KDF params (`Argon2id` salt `16 B`, memory `64 MiB`, iterations `3`, parallelism `1`).
- Ciphertext: `AES-256-GCM` (`12 B` random nonce, `16 B` tag) encrypting a versioned JSON/ZIP payload containing identities, people, groups, addresses, priority rules, settings, and (strictly **opt-in**, unchecked by default!) account credentials / PGP private keys.
- Never uploaded anywhere; exported/imported solely through Android's Storage Access Framework picker.

---

## 6. Plugin-Style Protocol Interface (`:core:protocol-api`)

```kotlin
enum class ProtocolType { MATRIX, XMPP, IRC, DELTA_CHAT, EMAIL, SIP, SMS, MUMBLE }

enum class SecurityLevel(val rank: Int) {
    PLAINTEXT(1),
    TRANSPORT_TLS(2),
    E2EE_UNVERIFIED(3),
    E2EE_VERIFIED(4),
}

data class ProtocolCapabilities(
    val supportsE2ee: Boolean,
    val supportsGroups: Boolean,
    val supportsThreads: Boolean,
    val supportsReplies: Boolean,
    val supportsReactions: Boolean,
    val supportsEdits: Boolean,
    val supportsRetractions: Boolean,
    val supportsTyping: Boolean,
    val supportsReadReceipts: Boolean,
    val supportsMedia: Boolean,
    val supportsVoiceNotes: Boolean,
    val supportsAudioCalls: Boolean,
    val supportsVideoCalls: Boolean,
    val supportsSearchRemote: Boolean,
    val supportsMultiPartyMerge: Boolean = false,
)

interface ProtocolPlugin {
    val type: ProtocolType
    val displayName: String
    val capabilities: ProtocolCapabilities
    fun createSession(account: Account, host: ProtocolHost): ProtocolSession
    fun onboardingSchema(): OnboardingDescriptor
    fun extensions(): List<ProtocolExtensionDescriptor> = emptyList()
}

interface ProtocolSession {
    val accountId: AccountId
    val state: StateFlow<ConnectionState>
    val events: Flow<ProtocolEvent>

    suspend fun connect(trigger: ConnectTrigger)
    suspend fun disconnect()
    suspend fun onNetworkChanged(available: Boolean, isMetered: Boolean)
    suspend fun onPowerStateChanged(dozeMode: Boolean, screenOn: Boolean)

    suspend fun sendMessage(request: SendRequest): SendResult
    suspend fun fetchHistory(scope: HistoryScope, cursor: String?): HistoryPage
    suspend fun performAction(action: ProtocolAction): ActionResult
}
```

**Preserving protocol-native capabilities (no flattening):**
- `ProtocolExtensionDescriptor` + sealed `ProtocolAction` allow each module to register extra screens, sheets, composer chips, and message metadata badges:
  - **IRC:** Bouncer networks (`soju` `BOUNCER`), channel modes/topic/bans, `/quote` & slash commands, WHOIS.
  - **XMPP:** MUC affiliations/roles/subject, OMEMO device list & QR verification, PEP Bookmarks 2, Jingle call stats.
  - **Matrix:** Spaces hierarchy, cross-signing & recovery key wizard, room encryption & power levels, SAS emoji/QR verification.
  - **Delta Chat:** SecureJoin QR (`OPENPGP4FPR:`), Verified Groups, Webxdc launcher & sandbox, `dcaccount:`/`dclogin:` QR import.
  - **Email:** Subject/To/Cc/Bcc composer fields, HTML/plaintext toggle, remote-image gate, folder drawer, raw headers viewer, PGP/Autocrypt keyring manager.
  - **SIP:** Dialpad, DTMF, hold/transfer, ZRTP SAS verification overlay, codec/ICE diagnostics.
  - **SMS:** SIM selector, live GSM-7/segment counter, SMSecure handshake/safety-number toggle, MMS APN settings.
  - **Mumble:** Nested channel tree, PTT / VAD calibration, X.509 certificate manager, local mute/deafen, positional audio XYZ toggle.

---

## 7. Delta Chat vs Email Coexistence

Both protocols use IMAP/SMTP under the hood, yet they remain **strictly separate modules** (`:protocol:deltachat` vs `:protocol:email`):
- `chatmail/core` owns Delta Chat's SQLite DB, `DeltaChat` IMAP folder, Autocrypt keys, and SecureJoin Verified Groups.
- BirMessenger + Angus Mail + PGPainless own Email's sync cursors, folders, JWZ threads, and OpenPGP keyring.
- Sharing a single mailbox between both modules risks colliding `\Seen` flags, double-moving messages, and corrupting Autocrypt state. Onboarding warns users against pointing both modules at the same mailbox; dedicated Chatmail relays avoid overlap completely.
- At the **Person** layer, a contact can simultaneously hold a `DELTA_CHAT` address and an `EMAIL` address with independent priority and fallback rules.

---

## 8. Self-Contained Background Connectivity

No Google Play Services or FCM is ever required. Connectivity is managed centrally by `:core:service`:

- **`ConnectionForegroundService`:**
  - Types declared dynamically per active task: `remoteMessaging` (persistent IM connections), `phoneCall` (active VoIP/SIP/Jingle/MatrixRTC call), `microphone` (active Mumble voice or voice recording).
  - Single low-priority collapsible persistent notification showing active connection count (e.g., *"3 accounts connected"*), per-account quick status on expand, and a pause action.
- **`ConnectionCoordinator`:**
  - Listens to `ConnectivityManager.NetworkCallback` (instant reconnect on Wi-Fi <-> cellular handoff) and `PowerManager` Doze/screen broadcasts.
  - Adapts keepalive intervals dynamically (active screen vs idle vs Doze maintenance window).
  - Schedules `WorkManager` (`2.12.0`) periodic fallback sync (every 15–30 min, network-constrained) for protocols where OEM task killers kill persistent sockets or polling is cheaper (Email, SMS sync check).
- **Optional `UnifiedPush` (`org.unifiedpush.android:connector:3.3.6`):**
  - Strictly opt-in in Settings -> Connectivity. If a user already runs a UnifiedPush distributor (ntfy, Sunup, etc.), Matrix (`Push Gateway`), XMPP (`XEP-0357`), and SIP (`RFC 8599`) can wake the app without keeping hot sockets open. Everything works out of the box with NO distributor installed.

### Battery vs Latency Tradeoff Table

| Protocol | Default Idle Mechanism | Typical Message Latency | Relative Battery Impact | Low-Battery / UnifiedPush Mode |
| --- | --- | --- | --- | --- |
| **Matrix** | Sliding Sync long-poll (`MSC4186`) | ~1–3 s | Low–Moderate (HTTP/2 keepalive) | UnifiedPush wakes sync on push |
| **XMPP** | TCP/TLS + `XEP-0198` SM + `XEP-0352` CSI | <1 s | Low (CSI suppresses traffic screen-off) | UnifiedPush (`XEP-0357`) wakes stream |
| **IRC** | TLS socket + adaptive `PING` (soju mux cuts to 1 socket!) | <1 s | Low (single socket per bouncer) | Disconnect on screen-off + `chathistory` catch-up |
| **Delta Chat** | `chatmail/core` IMAP `IDLE` loop | ~1–5 s | Moderate (per-account IDLE) | `WorkManager` 15 min poll option |
| **Email** | IMAP `IDLE` (opt-in real-time) or `WorkManager` poll | 1–5 s (IDLE) / 15 min (poll) | Low (poll default) / Moderate (IDLE) | JMAP EventSource or 15–60 min poll |
| **SIP** | TLS TCP + `RFC 5626` outbound keepalive | <1 s (calls) | Moderate (NAT keepalives) | Optional `RFC 8599` UnifiedPush wake |
| **SMS / MMS** | OS `SMS_DELIVER` / `WAP_PUSH_DELIVER` broadcast | Instant (OS-pushed) | **Near zero** | Native OS wake |
| **Mumble** | Connected on demand (voice room session) | Real-time (20–60 ms audio) | Active only while in a channel | Disconnected when idle |

---

## 9. Native Libraries, ABI Splits & APK Size Budget

Measured from Maven Central / Belledonne / GitHub Releases on **2026-12-25**:

| Component | License | 4-ABI Universal AAR/Raw | Est. Per-ABI (`arm64-v8a`) | Shared / Deduplicated? |
| --- | --- | --- | --- | --- |
| `org.matrix.rustcomponents:sdk-android:2026.12.22` | Apache-2.0 | `90.11 MB` | ~22–25 MB | Matrix only |
| `org.linphone.bundled:linphone-sdk-android:5.5.52` | GPL-3.0+ | `53.96 MB` | ~13–15 MB | SIP only |
| `chatmail/core` `deltachat-rpc-server:v2.73.0` | MPL-2.0 | ~35 MB (`arm64` 20 + `armv7` 15) | ~11 MB compressed / ~20 MB raw | Delta Chat only (`x86_64` needs source build) |
| `io.getstream:stream-webrtc-android:1.3.10` | Apache-2.0 | `19.65 MB` | ~5–6 MB | **Shared** by XMPP Jingle & MatrixRTC LiveKit |
| `net.zetetic:sqlcipher-android:4.22.0` | BSD-3-Clause | `3.93 MB` | ~1 MB | Shared DB |
| `io.livekit:livekit-android:2.32.0` | Apache-2.0 | `2.97 MB` | Pure Kotlin + shared WebRTC | MatrixRTC only |
| IRC, Email (Angus + PGPainless + JMAP), SMS (mmslib), Mumble (Concentus) | MIT/Apache/EPL/BSD | **0 B native** | **0 B native** | Pure JVM |
| **Estimated Total Download APK** | — | **~160–200 MB** | **~45–60 MB** | — |

**Packaging rules:**
- Dev CI builds `arm64-v8a` only (`-PabiMode=arm64`) for speed; release builds (`-PabiMode=release`) emit per-ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) **plus** a universal APK.
- `dependenciesInfo { includeInApk = false; includeInBundle = false }` for reproducible, zero-metadata F-Droid builds.
- `android.enableR8.fullMode=true` on release builds with verified consumer ProGuard rules per protocol library.

---

## 10. Security & Threat Model

### Protected Assets
- Message plaintext & metadata (local DB, caches, notifications).
- Account credentials, OAuth2 tokens, TLS client certificates, OpenPGP private keys, Matrix/OMEMO/SMSecure ratchets, Mumble X.509 keys.
- User's unified contact graph (which protocol addresses belong to the same real-world `Person` — sensitive correlation metadata!).

### Threat Actors & Controls
| Threat | Control |
| --- | --- |
| **Lost / stolen device or physical DB extraction** | SQLCipher `4.22.0` full-DB encryption; random 256-bit DB key wrapped by **Android Keystore** hardware-backed AES-GCM; `android:allowBackup="false"` (no cloud adb/Google backup leakage); optional biometric/PIN app lock & screenshot block (`FLAG_SECURE`) |
| **Malicious / compromised servers or network MITM** | TLS 1.2+/1.3 certificate validation strictly enabled by default; SNI enforced; IRC `STS`; optional per-server TOFU pin with explicit fingerprint prompt for self-signed IRC/Mumble/XMPP/IMAP servers; E2EE enabled by default on Matrix, XMPP (OMEMO), Delta Chat, Email (when peer key known via Autocrypt/PGP), SIP (SRTP/ZRTP), and opt-in SMSecure v3 |
| **Silent encryption downgrade** | Priority/fallback engine blocks automatic downgrade across `SecurityLevel` tiers without explicit user confirmation |
| **Untrusted rich content (Email HTML / Webxdc `.xdc`)** | Email HTML sanitized + external images/CSS blocked by default; Webxdc runs in an offline-locked `WebView` (`shouldInterceptRequest` zip-only allowlist, zero network egress, narrow JSON-RPC JS bridge) |
| **Cross-identity leakage** | All queries scoped by `identityId`; separate Matrix/Delta Chat data directories per `(identityId, accountId)` |
| **Supply-chain / telemetry leakage** | Zero analytics, zero crash-reporting SDKs, zero GMS/FCM; pinned exact versions; SHA-256 verification for downloaded `deltachat-rpc-server` binaries; secret scanning & `ktlint`/`detekt` in CI |
| **Residual risks (documented honestly)** | Rooted/OS-compromised devices can inspect runtime memory; cellular carriers always see SMS metadata (numbers, timestamps, segment counts); federated servers see non-E2EE metadata (room members, timestamps, email headers/subjects on OpenPGP mail) |

---

## 11. Design System & UX Architecture

- **Material 3** (`compose-bom:2026.12.00`, M3 `1.5.0`) with optional **dynamic color** (API 31+), high-contrast **light & dark** themes, coherent spacing scale (`4/8/12/16/24/32 dp`), typography tokens, and crisp protocol/encryption badge iconography (unobtrusive, color + shape + TalkBack label so it never relies on color alone).
- **Performance:** Skeleton loading placeholders instead of blocking spinners, `LazyColumn` with stable keys & `Paging`/cursor loading, optimistic outbound messages (`SENDING` -> `SENT`/`DELIVERED`/`READ`), FTS4 instant local search.
- **Organization UX:** Unified inbox filter chips (Identity, Group, Protocol, Unread), drag-to-reorder protocol priority in Person & Group sheets, one-tap pin & quick group assignment, "Add to existing person / Create new person" sheet directly from unknown incoming senders.
- **Accessibility & i18n:** Full TalkBack content descriptions, minimum `48 dp` touch targets, dynamic font scaling tested up to `2.0×`, WCAG AA contrast, 100% string-resource externalization (localization-ready).
- **System integrations:** Inline reply & mark-read notification actions, rich share-sheet target, camera/file picker, optional permission-gated local Android Contacts import.

---

## 12. CI/CD & Autonomous Milestone Roadmap

- **GitHub Actions ONLY** (zero local Gradle/SDK builds):
  1. `ktlintCheck` + `detekt`
  2. `testDebugUnitTest` (domain priority/fallback, non-destructive aggregation, IRCv3 parser, Mumble OCB2, SMSecure v3 wire codec, SQLCipher seam, Compose screenshot/logic tests where practical)
  3. `lintDebug`
  4. `assembleDebug` + `assembleRelease` (per-ABI splits; secret-backed signing if `SIGNING_*` secrets are set, otherwise ephemeral anonymous keystore during dev — pending Step 2.6 Q6)
  5. Upload APK artifacts & test/lint reports
- **Milestone Execution Order (each ends green in CI before next starts):**
  - **M0:** Research docs, architecture, feature matrix, ADRs, GitHub repo + green CI skeleton.
  - **M1:** App shell, `:core:model`, `:core:security`, `:core:database` (Room + SQLCipher + FTS), `:core:designsystem`, `:core:service` (foreground service + Doze/WorkManager coordinator), Koin wiring.
  - **M2:** `:protocol:fake`, Identity/Account CRUD, Person/Group/Priority/Fallback domain engine + tests, Unified Inbox & Unified Person timeline UI (with per-protocol toggle & drag-to-reorder).
  - **M3:** First real protocols end-to-end (vertical slices first: login -> text -> E2EE -> media -> extended features): **Matrix** -> **XMPP**.
  - **M4:** Remaining protocols (vertical slices): **IRC** -> **Delta Chat** -> **Email** -> **SMS/MMS + Encrypted SMS** -> **SIP** -> **Mumble**.
  - **M5:** Polish, TalkBack/accessibility sweep, encrypted `.birmbak` backup/export/import, release hardening, docs/matrix sync, signed release APK, final report.
