# BirMessenger

A **100% self-contained, local-first, zero-backend** multi-protocol Android messenger (`GPL-3.0-or-later`).

Unifies 8 open chat and voice protocols inside one native Kotlin / Jetpack Compose / Material 3 app organized around isolated **Identities** and user-curated **People** — with manual drag-to-reorder protocol priority, non-destructive unified timelines, and strict never-silent-encryption-downgrade fallback.

## Key Guarantees
- **Self-contained:** Every protocol engine, crypto library, call stack, and background connection manager ships inside the APK. Zero companion apps, zero Google Play Services, zero FCM, zero telemetry.
- **No BirMessenger backend:** Direct connections only to the user's own servers/networks.
- **Encrypted at rest & private:** Room + SQLCipher (`4.22.0`) with hardware-backed Android Keystore key wrapping, Argon2id + AES-256-GCM `.birmbak` local backup export/restore via SAF (incl. attachments, reactions, and call history), optional Biometric/PIN app lock, and `FLAG_SECURE`.
- **Android 8.0+ (`minSdk = 26`, `compileSdk = 37.2`, `targetSdk = 36`).**

## Implemented Protocols (v0.2.0)
| Protocol | Module | Engine & Key Features |
| --- | --- | --- |
| Matrix | `:protocol:matrix` | `sdk-android 26.12.17` + `livekit-android 2.32.0`: Sliding Sync, Olm/Megolm E2EE, SSSS recovery/backup, SAS emoji verification, encrypted media/voice, Spaces, moderation, threads, polls, UnifiedPush, MatrixRTC |
| XMPP | `:protocol:xmpp` | Smack `4.5.0` + `smack-omemo-signal` + `stream-webrtc`: Direct TLS/STARTTLS, OMEMO + trust store, OMEMO:2/SCE XML, SM, CSI, Carbons, MAM, HTTP Upload (`aesgcm://`), MUC/Bookmarks, XEP-0077/0393/0234/0272/0357, Jingle A/V |
| IRC / IRCv3 | `:protocol:irc` | Pure Kotlin Coroutines + `SSLSocket`: SASL `EXTERNAL`/`SCRAM-SHA-256`/`PLAIN`, STS, `soju`/`ZNC`, `BATCH`, `CHATHISTORY`, `multiline`, `MARKREAD`, `+typing`/`+reply`/`+draft/react`, slash commands, nick completion, channel tracker |
| Delta Chat | `:protocol:deltachat` | `chatmail/core v2.73.0` JSON-RPC (`jniLibs`): separate from Email; Autocrypt E2EE, chatlist sync, SecureJoin QR, verified groups, broadcasts, disappearing messages, media/voice, core backup/multi-device QR, offline Webxdc sandbox + Zip-Slip safe extractor |
| Email | `:protocol:email` | Angus Mail `2.0.5` + OkHttp JMAP + AppAuth + PGPainless `2.0.5` + BouncyCastle CMS: IMAPS `IDLE`/`CONDSTORE`/`QRESYNC`, JMAP, full composer (Subject/Cc/Bcc/attachments), PGP/MIME (`RFC 3156`), Autocrypt + Gossip, S/MIME, opt-in WKD/HKP, folders, Jsoup HTML sanitizer |
| SMS / MMS | `:protocol:sms` | `ROLE_SMS` + Fossify `mmslib 1.0.1` + **`signal-protocol-java 2.8.1`**: Signal Double Ratchet E2EE for both **SMSecure/Silence v3** (text multipart) and **DekuSMS** (chunked data-SMS port `10900`), 60-digit safety number, encrypted MMS blobs, multi-SIM, blocking, scheduling |
| SIP | `:protocol:sip` | Linphone SDK `5.5.52` + `core-telecom`: TLS + mandatory ZRTP/SRTP + SAS match UI, ICE/STUN/TURN, codec priority, outbound proxy, audio/video calls, DTMF dialpad, hold/mute/speaker/camera switch, blind transfer, call logs, `RFC 8599` push, `SIP MESSAGE` |
| Mumble | `:protocol:mumble` | Pure Kotlin mutual TLS (RSA-2048 `.p12` + TOFU) + `OCB2-AES128` UDP/`UDPTunnel` + Concentus `1.0.2`: live `AudioRecord`/`AudioTrack` w/ AEC/NS, nested channel tree, ACL perms, talking indicators, PTT/VAD, mute/deafen, local user mute, positional audio XYZ panning |
| RCS | — | *Won't (for now)* — no public Android SDK / `ROLE_RCS`; see [rcs.md](docs/research/rcs.md) |

## Building & CI
- Builds run on GitHub Actions (`.github/workflows/ci.yml`):
  - Default `main` builds use `-PabiMode=arm64` for fast iteration.
  - Release tags (`v*`) or `workflow_dispatch` with `release_build=true` use `-PabiMode=release` (per-ABI splits `arm64-v8a`, `armeabi-v7a`, `x86_64` + universal APK, downloading both `arm64-v8a` and `armeabi-v7a` Delta Chat RPC binaries).
- **Optional GitHub Actions Release Signing Secrets:**
  - `SIGNING_KEYSTORE_BASE64`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`
  - If unset, CI signs with an ephemeral anonymous keystore.
- See [docs/DELTACHAT_BUILD.md](docs/DELTACHAT_BUILD.md) for rebuilding `deltachat-rpc-server` from source (F-Droid).

## License
`GPL-3.0-or-later` — see [LICENSE](LICENSE).
