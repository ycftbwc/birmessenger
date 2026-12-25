# Mumble Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

Mumble is a low-latency, open-source voice conference system using a dual-channel protocol:
- **Control channel (TCP + TLS):** 6-byte framing (`[type: uint16 BE][length: uint32 BE]`) carrying `Mumble.proto` protobuf messages (`Version`, `Authenticate`, `ChannelState`, `UserState`, `TextMessage`, `CryptSetup`, `PermissionQuery`, `Ping`, etc.).
- **Voice channel (UDP + OCB2-AES128, with automatic TCP tunnel fallback):**
  - **Protocol < 1.5.0 (legacy):** Varint-encoded headers (`(codec << 5) | target`, e.g., `0x80` for Opus).
  - **Protocol >= 1.5.0 (modern):** Protobuf-encoded `MumbleUDP.proto` packets (`0x00` Audio, `0x01` Ping).
- **Audio codec:** **Opus** (48 kHz mono; optional positional audio float32 XYZ appended to Opus frames).
- **Auth:** Self-signed or CA-issued **X.509 client certificates** (PKCS#12 import/export + in-app generation) plus optional server password / registered user auth.

## 2. Reference Clients Studied (Feature Reference Only)

- **Mumla** (`quite/mumla`, GPL-3.0, active through `2026-10-23`, fork of Plumble): Android reference for certificate wizard, server list, nested channel tree, push-to-talk (PTT) floating/in-app button, voice activity detection (VAD), mute/deafen, text chat overlay, and positional audio settings.
- **Mumble Desktop** (BSD-3-Clause): Reference for Mumble 1.5 protobuf UDP support, ACL/permissions indicators, priority speaker, and recording/comment indicators.

## 3. Candidate Libraries Comparison

| Library / Approach | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| **`quite/humla`** (Jumble fork, Mumla's backend) | Git HEAD (`pushed 2026-10-23`) | **GPL-3.0** | Active (`pushed 2026-10-23`, 14 stars) | Native C++ JNI (`libopus`, `libspeex`) via custom NDK build | Moderate — proven Android service, **but NOT on Maven Central**, tightly coupled to legacy AIDL Service API, requires NDK build in CI, and lags on Mumble 1.5 `MumbleUDP.proto` |
| **`mumble-client-protocol`** (Rust crate) | Rolling (`lib.rs`) | BSD-3-Clause / MIT | Active | Requires custom UniFFI + `cargo-ndk` build | Moderate — clean Rust protocol (legacy + 1.5 UDP), but adds Rust CI toolchain overhead solely for Mumble |
| **Pure Kotlin Mumble 1.4/1.5 Engine + `io.github.jaredmdobson:concentus`** | **`1.0.2`** (Maven Central) | **BSD-3-Clause** (Concentus) | Stable pure-Java Opus 1.5.2 port | **0 B native libs!** Pure JVM, runs identically on every ABI | **Excellent** — zero NDK/JNI build burden, full control over Mumble 1.4 + 1.5 protobuf UDP, OCB2-AES128, TCP tunnel fallback, clean coroutine/Flow integration, trivial JVM unit tests |

## 4. Recommended Choice & Rationale

**Choice: Custom Pure Kotlin Mumble 1.4 / 1.5 Engine inside `:protocol:mumble` + `io.github.jaredmdobson:concentus:1.0.2` (Opus, BSD-3-Clause) + Protobuf Lite (or Wire) for `Mumble.proto`/`MumbleUDP.proto` + BouncyCastle (already present!) for X.509 client cert generation/import.**

Why:
1. **Zero NDK complexity in CI:** Unlike `humla` or Rust `mumble-client-protocol`, pure Kotlin + `Concentus` compiles cleanly in standard Gradle with zero native cross-compilation and zero extra `.so` weight.
2. **Modern Mumble 1.5 first-class:** Cleanly handles both legacy varint UDP (< 1.5) and `MumbleUDP.proto` (>= 1.5) plus automatic TCP tunnel fallback when mobile carriers block UDP.
3. **License cleanliness:** BSD-3-Clause `Concentus` fits GPL-3.0, AGPL-3.0, or Apache-2.0/MIT cleanly.
4. **Performance escape hatch:** On modern ARM64 phones, pure-Java `Concentus` easily handles single-stream Opus 48 kHz voice encode + few concurrent speakers; if CPU profiling on low-end devices ever shows strain, native `libopus` can be swapped strictly behind the `OpusCodec` interface without changing protocol logic.

## 5. Self-Contained Compliance & Android Integration Notes

- **Certificates:** Generate self-signed X.509 client certs in-app using BouncyCastle (already in classpath via Email/PGPainless), store PKCS#12 bytes encrypted in SQLCipher/Keystore, and allow user import/export via Android's Storage Access Framework file picker (allowed system component). Support TOFU pinning of self-signed Mumble server certificates (very common in Mumble communities!) with explicit fingerprint prompt.
- **Audio & Transmission Modes:** Android `AudioRecord` (`VOICE_COMMUNICATION` source + `AcousticEchoCanceler` / `NoiseSuppressor` when hardware supports it) + `AudioTrack` low-latency playback + per-user jitter buffer (20–60 ms adaptive) + **Push-to-Talk (PTT)** (in-app button, hardware volume-key optional toggle, headset button) and **Voice Activity Detection (VAD)** with configurable RMS threshold & hold-time.
- **Positional audio (P2):** Support sending/receiving optional float32 XYZ positional vectors in Opus packets and simple stereo L/R panning based on listener heading (head-tracking/game plugins are desktop-only; mark game-process hooks as `Won't`).
- **Foreground service:** Run active voice sessions under `ConnectionForegroundService` with `microphone` foreground service type (Android 14+ requirement) + persistent mute/disconnect notification actions.
- **Protocol-native capabilities preserved:** Nested channel tree, channel descriptions/user counts, server ACL indicators, self/local mute & deafen, priority speaker, channel & direct text chat, whispering/shouting targets (P2).

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| `OCB2-AES128` subtle nonce/tag bugs (Mumble crypt-state) | Implement exact official Mumble `CryptStateOCB2` test vectors in JVM unit tests + verify packet-loss resync (`CryptSetup`) & TCP tunnel fallback |
| Mobile carrier UDP blocking / NAT timeouts | Automatic fallback to TCP `UDPTunnel` message type `1` after missed UDP pings, with periodic recovery pings |
| Android `AudioRecord` / Bluetooth SCO routing glitches | Integrate `AudioManager` communication device API (`setCommunicationDevice` on API 31+) with clean release on disconnect |
| Pure-Java `Concentus` CPU cost during large 20+ speaker rooms | Cap concurrent active decoders & skip silent/DTX frames; benchmark early and keep `OpusCodec` interface swappable |
