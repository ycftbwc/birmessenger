# BirMessenger

A **100% self-contained, local-first, zero-backend** multi-protocol Android messenger (`GPL-3.0-or-later`).

Unifies 8 open chat and voice protocols inside one native Kotlin / Jetpack Compose / Material 3 app organized around isolated **Identities** and user-curated **People** — with manual protocol priority reordering, non-destructive unified timelines, and strict never-silent-encryption-downgrade fallback.

## Key Guarantees
- **Self-contained:** Every protocol engine, crypto library, call stack, and background connection manager ships inside the APK. Zero companion apps, zero Google Play Services, zero FCM, zero telemetry.
- **No BirMessenger backend:** Direct connections only to the user's own servers/networks.
- **Encrypted at rest:** Room + SQLCipher (`4.22.0`) with hardware-backed Android Keystore key wrapping, plus Argon2id + AES-256-GCM `.birmbak` local backup export/restore via SAF.
- **Android 8.0+ (`minSdk = 26`, `compileSdk = 37.2`, `targetSdk = 36`).**

## Implemented Protocols (v0.1.0)
| Protocol | Module | Engine | Notes |
| --- | --- | --- | --- |
| Matrix | `:protocol:matrix` | `sdk-android 26.12.17` + `livekit-android 2.32.0` | Sliding Sync, Olm/Megolm E2EE, in-app MatrixRTC |
| XMPP | `:protocol:xmpp` | Smack `4.5.0` + `smack-omemo-signal` + `stream-webrtc` | SM, CSI, Carbons, MAM, XEP-0444/0461/0424/0454/0353 |
| IRC / IRCv3 | `:protocol:irc` | Custom Kotlin Coroutines + `SSLSocket` | SASL `SCRAM-SHA-256`/`PLAIN`, STS, `chathistory`, `multiline`, `soju`/ZNC |
| Delta Chat | `:protocol:deltachat` | `chatmail/core v2.73.0` JSON-RPC (`jniLibs`) | Separate from Email; Autocrypt, offline Webxdc sandbox |
| Email | `:protocol:email` | Angus Mail `2.0.5` + OkHttp JMAP + AppAuth + PGPainless `2.0.5` | Built-in OpenPGP/Autocrypt (no OpenKeychain), Jsoup HTML sanitizer |
| SMS / MMS | `:protocol:sms` | `ROLE_SMS` + Fossify `mmslib 1.0.1` + BouncyCastle X25519 | Dual encrypted SMS: **SMSecure v3** (text) + **DekuSMS** (data SMS) |
| SIP | `:protocol:sip` | Linphone SDK `5.5.52` + `core-telecom` | TLS + mandatory ZRTP/SRTP, SAS verification, `SIP MESSAGE` |
| Mumble | `:protocol:mumble` | Pure Kotlin TLS/UDP `OCB2-AES128` + Concentus `1.0.2` | Control framing, varints, 48 kHz Opus, PTT/VAD |
| RCS | — | *Won't (for now)* | No public Android SDK / `ROLE_RCS`; see [rcs.md](docs/research/rcs.md) |

## Building & CI
- Builds run on GitHub Actions (`.github/workflows/ci.yml`):
  - Default `main` builds use `-PabiMode=arm64` for fast iteration.
  - Release tags (`v*`) or `workflow_dispatch` with `release_build=true` use `-PabiMode=release` (per-ABI splits `arm64-v8a`, `armeabi-v7a`, `x86_64` + universal APK, downloading both `arm64-v8a` and `armeabi-v7a` Delta Chat RPC binaries).
- **Optional GitHub Actions Release Signing Secrets:**
  - `SIGNING_KEYSTORE_BASE64`
  - `SIGNING_KEYSTORE_PASSWORD`
  - `SIGNING_KEY_ALIAS`
  - `SIGNING_KEY_PASSWORD`
  - If unset, CI signs with an ephemeral anonymous keystore.
- See [docs/DELTACHAT_BUILD.md](docs/DELTACHAT_BUILD.md) for rebuilding `deltachat-rpc-server` from source (F-Droid).

## License
`GPL-3.0-or-later` — see [LICENSE](LICENSE).
