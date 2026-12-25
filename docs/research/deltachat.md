# Delta Chat Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

Delta Chat (`chatmail/core`) implements decentralized instant messaging over standard email infrastructure (IMAP/SMTP) with **mandatory Autocrypt E2EE**, instant zero-config **Chatmail relays**, **Verified Groups** via SecureJoin QR (`OPENPGP4FPR:`), and sandboxed **Webxdc** mini-apps.

### Target Features & Capabilities
- **Accounts & Onboarding:** `dcaccount:` (instant chatmail relay provisioning) and `dclogin:` QR / manual IMAP+SMTP setup, multi-device transfer (`backup` / second-device QR).
- **E2EE & Verification:** Automatic Autocrypt encryption, SecureJoin QR (`OPENPGP4FPR:`) verified contacts & Verified Groups, key verification fingerprints, opportunistic vs guaranteed E2EE indicators.
- **Messaging:** 1:1 chats, groups, broadcast lists, replies, reactions, message edits, deletion/retraction, disappearing messages, read receipts (`MDN`), voice messages, images/files, live location streaming, polls.
- **Webxdc:** `.xdc` zip-packaged HTML5/JS apps synced over email status updates (`sendWebxdcStatusUpdate` / `getWebxdcStatusUpdates`) inside a strictly offline sandboxed `WebView`.

## 2. Reference Clients Studied (Feature Reference Only)

- **Delta Chat Android** (`deltachat/deltachat-android`, GPL-3.0): Official Android client; reference for SecureJoin UX, Webxdc sandbox API, Chatmail QR onboarding, and multi-device backup transfer.
- **Delta Chat Desktop**: Reference for modern JSON-RPC 2.0 integration against `chatmail/core` (`deltachat-rpc-server`).

## 3. Candidate Libraries Comparison

| Option | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| **`chatmail/core` `deltachat-rpc-server` (official Android binary + JSON-RPC 2.0 over stdio)** | **`v2.73.0`** (released `2026-12-21`) | **MPL-2.0** | Very active (`pushed 2026-12-25`, 961 stars) | **`arm64-v8a`: ~20 MB raw (~11 MB `.tgz`)**, **`armeabi-v7a`: ~15 MB raw (~9 MB `.tgz`)** | **Excellent** — official upstream path; `libdeltachat` C-FFI is explicitly being deprecated by upstream in favor of JSON-RPC! Works cleanly on Android 10–16 via `jniLibs/<abi>/libdeltachat_rpc_server.so` |
| `deltachat-android` JNI bindings (`libnative-utils.so` + `Rpc.java`) | Unreleased to Maven (`chatmail/core#7286` still Open) | MPL-2.0 | Maintained only inside `deltachat-android` monorepo | Similar Rust binary size + JNI glue | Poor for external embedding — not published on Maven Central; requires vendoring JNI glue + `cargo-ndk` Rust builds of a deprecating FFI layer |
| Reimplementing Delta Chat in Kotlin | N/A | N/A | N/A | 0 B | **Rejected** — `TASK.md` forbids reimplementing when the official Rust core can be embedded |

## 4. Recommended Choice & Rationale

**Choice: Embed `chatmail/core` `deltachat-rpc-server` `v2.73.0` (MPL-2.0) speaking JSON-RPC 2.0 over stdin/stdout.**

Why:
1. **Official future-proof API:** `chatmail/core` explicitly notes `libdeltachat` is being deprecated in favor of `deltachat-rpc-server` JSON-RPC 2.0.
2. **Android 10–16 W^X compliance:** Packaging the executable binary as `app/src/main/jniLibs/<abi>/libdeltachat_rpc_server.so` (with `android:extractNativeLibs="true"` or packaging compatible exec handling — note API 29+ forbids executing from writable app data dirs, ONLY `applicationInfo.nativeLibraryDir` is executable!). Verify execution under `targetSdk = 36` in M4 CI + device test.
3. **CI speed & reproducibility (Step 2.6 Q5):** GitHub Releases publishes official reproducibly-built `deltachat-rpc-server-arm64-v8a-android` and `deltachat-rpc-server-armeabi-v7a-android` binaries with SHA-256 checksums. (Note: `x86_64` Android binary is not attached to v2.73.0 release assets — build via `cargo-ndk` or document `arm64-v8a`/`armeabi-v7a` primary support for Delta Chat + optional `x86_64` Rust build script for F-Droid/emulators.)
4. **License friendly:** MPL-2.0 is file-level copyleft and cleanly compatible with GPL-3.0-or-later, AGPL-3.0-or-later, and Apache-2.0/MIT (with source availability for any modified core files).

## 5. Overlap & Distinction vs Email Module

Although Delta Chat rides on IMAP/SMTP underneath, **Delta Chat (`:protocol:deltachat`) and Email (`:protocol:email`) MUST remain strictly separate protocol modules**:

| Aspect | `:protocol:deltachat` | `:protocol:email` |
| --- | --- | --- |
| Primary Mental Model | Instant messenger (chats, groups, reactions, SecureJoin, Webxdc) | Full email client (subjects, To/Cc/Bcc, folders, HTML/text, JWZ threads, OpenPGP) |
| State & Transport Owner | `chatmail/core` owns its own SQLite DB, IMAP/SMTP IDLE loops, `DeltaChat` folder, and Autocrypt keystore | BirMessenger + Angus Mail + PGPainless own sync state, IMAP/JMAP cursors, and PGP keyring |
| Risk if Merged on Same Mailbox | Double-moving/marking messages `\Seen`, colliding `DeltaChat` folder rules, corrupting Autocrypt gossip state | Breaking standard email folder rules & duplicate notifications |
| User-Facing Unification | Both protocols can attach to the **same `Person`** as separate `PersonAddress` rows (`DELTACHAT` vs `EMAIL`) with independent priority/fallback! | Same unified Person timeline with clear protocol badges (`Δ` vs `✉`) |

Guidance shown during onboarding: warn users not to register the exact same email account as both an Email account and a Delta Chat account unless they understand the folder implications (Chatmail relays like `nine.testrun.org` are dedicated Delta Chat mailboxes).

## 6. Self-Contained Compliance & Webxdc Sandbox

- **No Delta Chat app required.**
- **Webxdc security sandbox (P1/P2):** Load `.xdc` zip entries strictly via `WebViewClient.shouldInterceptRequest` returning local bytes only; **block every `http://`, `https://`, `ws://`, `wss://`, and file-outside-archive request**; disable mixed content, geolocation, and external intent launches; enforce strict CSP header (`default-src 'self' data: blob:`); inject `window.webxdc` bridge wired strictly to `sendWebxdcStatusUpdate` / `getWebxdcStatusUpdates` over JSON-RPC.
- **Background I/O:** Run `deltachat-rpc-server` child process managed by `ConnectionForegroundService` with `maybeNetwork()` calls on `NetworkCallback` transitions and clean `SIGTERM` shutdown.

## 7. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Executing `libdeltachat_rpc_server.so` from `nativeLibraryDir` under `targetSdk = 36` & SELinux | Use `jniLibs` packaging with `extractNativeLibs = true` (tested empirically early in M4); fallback plan is JNI wrapper built from `chatmail/core` if SELinux blocks `execve` on future Android builds |
| Missing prebuilt `x86_64` Android asset on GitHub Releases | Gracefully report unsupported ABI on `x86_64` emulators or compile `x86_64-linux-android` via `cargo-ndk` in an optional CI workflow |
| Webxdc untrusted HTML/JS attack surface | Strict network-blocked `WebView`, isolated cookie/storage dir per Webxdc instance, narrow JS bridge API with JSON validation, user tap required to launch |
