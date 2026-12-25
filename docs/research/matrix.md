# Matrix Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

Matrix is an open, federated, E2EE-capable real-time communication protocol (Matrix Spec v1.12+). Modern clients replace legacy `/sync` with **Simplified Sliding Sync (`MSC4186` / `MSC3575`)** and legacy WebRTC 1:1 calling with **MatrixRTC (`MSC4143`)** over **LiveKit SFU transport (`MSC4195`)**.

### Target Specifications & Extensions
| Area | Spec / MSC | Purpose |
| --- | --- | --- |
| Sync & Auth | Client-Server API, Simplified Sliding Sync (`MSC4186`), OAuth2 / Native OIDC (`MSC2967`/`MSC3861`) | Fast cold-start room list sync, modern SSO via system browser / Custom Tabs |
| E2EE & Identity | Olm/Megolm (`vodozemac`), Cross-Signing, Secret Storage / Key Backup (`SSSS`), SAS Emoji & QR Verification | Default E2EE, multi-device trust, encrypted message history recovery |
| Messaging & Rooms | Timelines, Spaces, Threads (`MSC3440`), Replies, Reactions, Edits, Redactions, Read Receipts, Typing, Encrypted Media & Voice Notes, Polls | Full Element X / FluffyChat parity |
| Calls (MatrixRTC) | `MSC4143` (MatrixRTC membership & E2EE key exchange), `MSC4195` (LiveKit transport / JWT focus) | In-app 1:1 & group audio/video calls with NO external Element Call / Jitsi app |
| Push | Matrix Push Gateway API (UnifiedPush optional) | Optional wake-up without Google Play Services / FCM |

## 2. Reference Clients Studied (Feature Reference Only)

- **Element X Android** (AGPL-3.0): Official flagship Android client built on `matrix-rust-sdk` + `element-call-android`. Reference for Sliding Sync speed, timeline UX, cross-signing/recovery flow, Spaces, and native MatrixRTC calls.
- **FluffyChat** (AGPL-3.0): Reference for approachable onboarding, clean sticker/reaction UX, and low-friction multi-account switching.

## 3. Candidate Libraries Comparison

| Library | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| **`org.matrix.rustcomponents:sdk-android`** | **`2026.12.22`** (published `2026-12-22`) | **Apache-2.0** | Very active (`pushed 2026-12-24`; powers Element X) | **`90.11 MB`** 4-ABI AAR (`aarch64`, `armv7`, `x86_64`, `x86`); **~22–25 MB per ABI** split | **Excellent** — official UniFFI Kotlin bindings; `minSdk = 21`; complete Sliding Sync, `vodozemac` E2EE, cross-signing, key backup, timelines, Spaces |
| `matrix-android-sdk2` (legacy Element) | Maintenance-only | Apache-2.0 | Superseded by `matrix-rust-sdk` | Pure Kotlin + Rust crypto AAR | Poor — deprecated direction; lacks Simplified Sliding Sync |
| `Trixnity` (KMP) | Active | LGPL-3.0 | Active | Smaller JVM + native Olm | Good alternative, but lags `matrix-rust-sdk` in Sliding Sync maturity, Rust crypto performance, and Element X parity |
| **Calls Option A: `io.livekit:livekit-android`** + custom `MSC4143`/`MSC4195` controller | **`2.32.0`** (released `2026-12-10`) | **Apache-2.0** | Very active | **`2.97 MB`** AAR + shared WebRTC (`19.65 MB` 4-ABI `stream-webrtc-android`, shared with XMPP Jingle!) | **Excellent for GPL-3.0 / Apache-2.0** — native Kotlin SDK, in-app E2EE SFU calls, zero AGPL obligation |
| **Calls Option B: `io.element.android:element-call`** (`element-call-android` + `matrix-rust-rtc`) | **`v0.2.0`** (released `2026-12-03`) | **AGPL-3.0-only** (or commercial) | Active (RC status, `pushed 2026-12-10`) | Bundles `matrix-rust-rtc` native `.so` | Excellent ONLY if app chooses **AGPL-3.0-or-later**; early `0.x` API surface may churn |

## 4. Recommended Choice & Rationale

- **Messaging, Sync & E2EE: `org.matrix.rustcomponents:sdk-android:2026.12.22`** (Apache-2.0). Official, actively released every few days, battle-tested by Element X, and completely self-contained.
- **In-App Calls (MatrixRTC) — Depends on Step 2.6 Q1 License:**
  - Under **GPL-3.0-or-later** *(recommended)* or **Apache-2.0/MIT**: **`io.livekit:livekit-android:2.32.0`** (Apache-2.0) paired with a focused Kotlin MatrixRTC controller implementing `MSC4143` call membership state events, `MSC4195` LiveKit JWT focus discovery (`/.well-known/matrix/client`), and per-participant E2EE frame keys exchanged over Matrix to-device events. Shares WebRTC native binaries with XMPP Jingle to save APK size!
  - Under **AGPL-3.0-or-later**: **`io.element.android:element-call:0.2.0`** (`element-call-android` / `matrix-rust-rtc`) is viable directly, though API churn at `0.x` should be watched.

**Strict self-contained compliance:** Neither path launches Element Call, Jitsi Meet, or an external browser for calls. Custom Tabs is used solely for homeserver OAuth2/OIDC SSO login (explicitly permitted Android system component).

## 5. Self-Contained Compliance & Android Integration Notes

- **Rust SDK state directory isolation:** Store each Matrix `Account`'s SQLite crypto/state store inside `noBackupFilesDir/matrix/<identityId>/<accountId>/` with its database passphrase wrapped by Android Keystore.
- **Homeserver compatibility:** Support both `MSC4186` Simplified Sliding Sync and clear user-facing diagnostics if a legacy homeserver lacks Sliding Sync (or enable the Rust SDK's sync compatibility layer where available).
- **ABI split necessity:** `sdk-android-2026.12.22.aar` alone is `90.11 MB` across 4 ABIs. Shipping per-ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) reduces its contribution to ~22–25 MB per APK.
- **Protocol-native capabilities preserved:** Matrix Spaces hierarchy, room power levels/moderation, threads (`MSC3440`), room encryption toggles (never silently downgrade an encrypted room), SAS emoji & QR cross-signing verification, recovery key backup/restore, and MatrixRTC group call controls.
- **Background connectivity:** Long-lived sync loop inside `ConnectionForegroundService` (with backoff/suspend on Doze) + optional UnifiedPush (`Matrix` HTTP push gateway registration) when available.

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Large AAR size (`90.11 MB` 4-ABI) | Mandatory ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) + `dependenciesInfo` disabled for reproducible builds |
| Frequent `matrix-rust-components-kotlin` API changes (`2026.12.22` date-versioned) | Pin exact version in `gradle/libs.versions.toml` and encapsulate all UniFFI calls inside `:protocol:matrix` |
| MatrixRTC `MSC4143`/`MSC4195` evolution across homeservers | Encapsulate behind `MatrixCallController`; handle focus-discovery failures cleanly with clear inline diagnostics (never launch an external app) |
| AGPL-3.0 license contamination | Do NOT pull `element-call-android` / `matrix-rust-rtc` unless user explicitly picks `AGPL-3.0-or-later` in Step 2.6 Q1 |
