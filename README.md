# BirMessenger

A **100% self-contained, local-first, zero-backend** multi-protocol Android messenger (GPL-3.0-or-later).

Unifies open chat and voice protocols inside one native Kotlin / Jetpack Compose / Material 3 app organized around isolated **Identities** and user-curated **People** — with manual drag-to-reorder protocol priority, non-destructive unified timelines, and strict never-silent-encryption-downgrade fallback.

## Key Guarantees
- **Self-contained:** Every protocol engine, crypto library, call stack, and background connection manager ships inside the APK. Zero companion apps, zero Google Play Services, zero FCM, zero telemetry.
- **No BirMessenger backend:** Direct connections only to the user's own servers/networks.
- **Encrypted at rest:** Room + SQLCipher (`4.22.0`) with hardware-backed Android Keystore key wrapping; optional Argon2id + AES-256-GCM `.birmbak` local backup export.
- **Android 8.0+ (`minSdk = 26`, `compileSdk = 37.2`, `targetSdk = 36`).**

## Planned Protocols
| Protocol | Engine | Notes |
| --- | --- | --- |
| Matrix | `matrix-rust-sdk` + `livekit-android` (MatrixRTC) | Sliding Sync, Olm/Megolm, in-app A/V calls |
| XMPP | Smack `4.5.0` + OMEMO + `stream-webrtc-android` | `XEP-0479`, MAM, Carbons, MUC, Jingle A/V |
| IRC / IRCv3 | Custom Kotlin Coroutines engine (zero Netty) | TLS, SASL, `chathistory`, `multiline`, `soju`/ZNC |
| Delta Chat | Official `chatmail/core` `deltachat-rpc-server` (JSON-RPC) | Separate from Email; Autocrypt, Verified Groups, offline Webxdc |
| Email | Angus Mail `2.0.5` + JMAP `0.9.0` + AppAuth + PGPainless `2.0.5` | Built-in OpenPGP/Autocrypt (no OpenKeychain) |
| SMS / MMS | `ROLE_SMS` + Fossify `mmslib` | Dual encrypted SMS: **SMSecure v3** + **DekuSMS** |
| SIP | Linphone SDK `5.5.52` + `core-telecom` | TLS, SRTP, ZRTP, `SIP MESSAGE`, A/V calls |
| Mumble | Custom Kotlin Mumble 1.4/1.5 + `Concentus` Opus | X.509 certs, OCB2-AES128, TCP tunnel, PTT/VAD |
| RCS | *Won't (for now)* | No public Android P2P RCS SDK or `ROLE_RCS` ([details](docs/research/rcs.md)) |

## Documentation
- [Architecture](docs/ARCHITECTURE.md)
- [Feature Matrix](docs/FEATURE_MATRIX.md)
- [Decisions (ADRs)](docs/DECISIONS.md)
- [Protocol Research](docs/research/)

## Building (GitHub Actions CI)
All builds, unit tests, lint, static analysis (`ktlint` + `detekt`), and signed APKs run via `.github/workflows/ci.yml`:
- **Dev CI (default):** `-PabiMode=arm64` (`arm64-v8a` only for fast CI iteration).
- **Releases (`v*` tags / manual dispatch):** `-PabiMode=release` (per-ABI splits for `arm64-v8a`, `armeabi-v7a`, `x86_64` + universal APK).

### Release Signing Secrets
Configure these repository secrets in GitHub Settings -> Secrets and variables -> Actions to sign releases with your persistent key:
- `SIGNING_KEYSTORE_BASE64` — Base64-encoded JKS/PKCS12 keystore
- `SIGNING_KEYSTORE_PASSWORD` — Keystore password
- `SIGNING_KEY_ALIAS` — Key alias inside the keystore
- `SIGNING_KEY_PASSWORD` — Private key password

When these secrets are unset, CI falls back to an ephemeral anonymous keystore so builds still produce installable signed APKs during development.

## License
Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`). See [LICENSE](LICENSE).
