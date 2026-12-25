# SIP Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

SIP provides open federated VoIP calling and instant messaging across PBX servers, VoIP providers, and direct peer accounts. Modern mobile SIP requires strong transport/media encryption, NAT traversal, battery-aware push-friendly registration, and native OS call integration.

### Target Specifications & Extensions
| Area | RFCs / Specs | Purpose |
| --- | --- | --- |
| Signaling & IM | `RFC 3261` (SIP), `RFC 3428` (`SIP MESSAGE`), `RFC 5626` (Outbound keepalive) | Registration, calls, hold/transfer/DTMF, SIP text messaging |
| Security | TLS signaling (`SIPS`), `SRTP` (`RFC 3711`, SDES & DTLS-SRTP), **`ZRTP` (`RFC 6189`)** | Encrypted signaling + peer-to-peer SAS-verified encrypted media |
| NAT & Media | `ICE`/`STUN`/`TURN` (`RFC 8445`/`8489`/`8656`), Opus, G.722, PCMU/PCMA, VP8, H.264 | Reliable audio/video traversal across mobile NATs |
| OS Integration | `androidx.core:core-telecom:1.1.0` (`minSdk = 26`) | Native call UI, Bluetooth routing, lock-screen answer, audio focus |
| Push-friendly Design | `RFC 8599` (SIP Push Notifications — optional UnifiedPush) | Graceful re-registration & wake-up without mandatory FCM |

## 2. Reference Clients Studied (Feature Reference Only)

- **Linphone Android** (GPL-3.0, v6.2.11 released Dec 2026): Feature reference for ZRTP SAS verification UX, multi-account SIP settings, audio/video codecs, DTMF dialpad, call transfer/conference, and SIP MESSAGE.
- **Baresip Studio** (`juha-h/baresip-studio`, BSD-3-Clause, v96.1.7 released `2026-12-25`): Reference for lean, privacy-focused, push-free SIP operation with TLS/WSS, ZRTP, DTLS-SRTP, and Android Telecom integration.

## 3. Candidate Libraries Comparison

| Library | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| **`org.linphone.bundled:linphone-sdk-android`** | **`5.5.52`** (via `download.linphone.org/releases/maven_repository`) | **GPL-3.0-or-later** (or commercial Belledonne license) | Very active (releases multiple times/month through Dec 2026) | **`53.96 MB`** 4-ABI AAR (**~13–15 MB per ABI** split) | **Excellent** — zero NDK build in CI; complete SIP, audio/video, Opus, VP8/H.264, TLS, SRTP, **ZRTP**, ICE/STUN/TURN, `SIP MESSAGE`, Kotlin bindings |
| **`baresip`** (`juha-h/baresip-studio` / `baresip/baresip`) | App `96.1.7` (`2026-12-25`) | **BSD-3-Clause** | Very active (`pushed 2026-12-25`) | Smaller (~5–8 MB/ABI est.) | Moderate — BSD-licensed, TLS/ZRTP/SRTP/MESSAGE capable, **but no Maven AAR**; requires compiling `libre`, `baresip`, `openssl`, `opus`, `zrtp` via Android NDK in CI (`baresip/baresip-android` sample repo is stale since 2022) |
| **`PJSIP` / `PJSUA2`** | Rolling | GPL-2.0-or-later | Active | ~6–10 MB/ABI | Moderate — no official Android Maven AAR, requires SWIG + NDK CI build, lacks built-in ZRTP without third-party patches |

## 4. Recommended Choice & Rationale

**Primary Choice (if GPL-3.0-or-later or AGPL-3.0-or-later selected in Step 2.6 Q1): `org.linphone.bundled:linphone-sdk-android:5.5.52`.**

Why:
1. **Complete feature parity on day one:** Native ZRTP, DTLS-SRTP/SDES-SRTP, TLS, ICE/STUN/TURN, Opus/G.722/VP8/H.264, `SIP MESSAGE`, DTMF, hold/resume, blind/attended transfer, and video calls out of the box.
2. **Zero NDK build overhead in CI:** Consumed directly from Belledonne's official Maven repository (`https://download.linphone.org/releases/maven_repository`), keeping GitHub Actions CI builds fast and reliable.
3. **Zero external softphone/dialer apps:** Everything runs inside BirMessenger's process with `ConnectionForegroundService` (`phoneCall` / `microphone` / `camera` types) and `androidx.core:core-telecom:1.1.0`.

**Fallback Choice (ONLY if user picks Apache-2.0 / MIT in Step 2.6 Q1):** Cross-compile **`baresip` (BSD-3-Clause)** via Android NDK in CI. Significantly higher CI/JNI maintenance cost.

## 5. Self-Contained Compliance & Android Integration Notes

- **Telecom framework:** Register calls with `CallsManager` from `androidx.core:core-telecom:1.1.0` so system Bluetooth headsets, car kits, Android Auto call state, and GSM call interruption work seamlessly.
- **No FCM required:** Maintain persistent TLS TCP registration inside `ConnectionForegroundService` with `RFC 5626` keepalives tuned for battery vs incoming-call latency. Support optional `RFC 8599` UnifiedPush wake-ups for servers that expose a push gateway.
- **Security defaults:** Prefer `SIPS`/TLS transport and `ZRTP` (or `SRTP` when server mandates SDES/DTLS-SRTP); show the 4-character ZRTP Short Authentication String (SAS) during calls for manual MITM verification. Never silently downgrade encrypted media to cleartext RTP without explicit user warning.
- **Protocol-native capabilities preserved:** Codec priority, STUN/TURN/ICE config, outbound proxy, DTMF keypad (RFC 2833 / SIP INFO), ZRTP SAS verification, call transfer, registration status, SIP URI dialing.

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| GPL-3.0 copyleft on Linphone SDK | Requires project license GPL-3.0-or-later or AGPL-3.0-or-later (asked in Step 2.6 Q1) |
| External Maven repo (`download.linphone.org`) availability | Pin exact version `5.5.52`, enable Gradle dependency caching in GitHub Actions, verify artifact integrity |
| `53.96 MB` 4-ABI AAR weight | Per-ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`) keep Linphone to ~13–15 MB per APK |
| Incoming SIP calls missed under aggressive Doze / OEM killers | Persistent `remoteMessaging` / `specialUse` foreground service socket + clear battery-optimization prompt in SIP onboarding + optional `RFC 8599` UnifiedPush |
