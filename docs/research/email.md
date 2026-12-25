# Email Research (IMAP / SMTP / JMAP + Built-in OpenPGP)

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Current Specifications (2026)

Email supports universal reachability with anyone on the internet. BirMessenger aims to present email smoothly inside chat-style conversations **without stripping normal email capability** (subjects, To/Cc/Bcc, attachments, folders, HTML/plaintext toggle, raw headers, OpenPGP signing/encryption).

### Target Specifications & Extensions
| Area | RFCs / Specs | Purpose |
| --- | --- | --- |
| Receiving | IMAP4rev1 (`RFC 3501`), IMAP4rev2 (`RFC 9051`), `IDLE` (`RFC 2177`), `CONDSTORE` (`RFC 4551`), `QRESYNC` (`RFC 5162`), `UIDPLUS` (`RFC 4315`), `MOVE` (`RFC 6851`), `SPECIAL-USE` (`RFC 6154`) | Push-like folder monitoring, incremental delta sync, reliable mailbox mapping |
| Sending | SMTP (`RFC 5321`), Implicit TLS (`RFC 8314`, port 465) & `STARTTLS` (587) | Encrypted submission |
| Auth | Password/App Password, `XOAUTH2`, `OAUTHBEARER` (`RFC 7628`) via system browser / Custom Tabs (PKCE) | Gmail/Fastmail/Outlook/Nextcloud/custom OIDC without embedded WebViews |
| Modern Protocol (P1) | JMAP Core (`RFC 8620`) & JMAP Mail (`RFC 8621`) + EventSource push | Modern JSON batch sync (Fastmail, Stalwart, Cyrus) |
| Format & Threading | MIME (`RFC 2045–2049`), `In-Reply-To` / `References` / JWZ threading | Accurate conversation grouping while preserving full mail headers |
| Built-in E2EE (NO OpenKeychain!) | OpenPGP (`RFC 9580` / `RFC 4880`), PGP/MIME (`RFC 3156`), Autocrypt Level 1 (`Autocrypt` & `Autocrypt-Gossip` headers) | Completely self-contained encryption/signing + key generation/import/export |

## 2. Reference Clients Studied (Feature Reference Only)

- **Thunderbird for Android / K-9 Mail** (Apache-2.0): Gold standard for Android IMAP/SMTP/OAuth2/folder sync, JMAP backend integration (`rs.ltt.jmap`), and Autocrypt UX.
- **FairEmail** (GPL-3.0): Reference for power-user email privacy (remote image blocking, tracking link stripping, raw header inspection, strict TLS, HTML sanitization, battery-friendly IDLE watchdog).

## 3. Candidate Libraries Comparison

| Role | Library | Verified Version | License | Maintenance Status (Dec 2026) | Native Size / ABI Impact | Android Suitability |
| --- | --- | --- | --- | --- | --- | --- |
| IMAP/SMTP | **`org.eclipse.angus:angus-mail`** | **`2.0.5`** (released `2026-02-27`) | **EPL-2.0** (with GPL-2.0-CE secondary) | Active (`pushed 2026-12-15`) | Pure JVM | **Excellent** — official Jakarta Mail 2.1 Android-compatible impl; supports `IDLE`, `CONDSTORE`, `QRESYNC`, `XOAUTH2` |
| IMAP/SMTP (alt) | Thunderbird Android internal `mail` module | Unreleased | Apache-2.0 | Active inside monorepo | Pure Kotlin | Poor for external embedding — not published to Maven Central; tightly coupled to K-9 internals |
| JMAP | **`rs.ltt.jmap:jmap-client`** | **`0.9.0`** | **Apache-2.0** | Maintained (used by Thunderbird Android & Ltt.rs) | Pure JVM | **Excellent** — mature RFC 8620/8621 client with batch calls & back-references |
| JMAP (alt) | `Awesome-Technologies/kmp-jmap-client` | Rolling | Check upstream | Newer KMP alternative | Pure Kotlin | Secondary option; `rs.ltt.jmap` is more battle-tested on Android |
| OAuth2 | **`net.openid:appauth`** + **`androidx.browser:browser`** | **`0.11.1`** + **`1.10.0`** | **Apache-2.0** | Stable | Pure JVM / AndroidX | **Excellent** — PKCE Custom Tabs flow; system browser only (allowed by self-contained rule) |
| **Built-in OpenPGP** | **`org.pgpainless:pgpainless-core`** (on BouncyCastle `1.87`) | **`2.0.5`** (released `2026-11-18`) | **Apache-2.0** (BC MIT-like) | Very active (`pushed 2026-12-16`) | Pure JVM (~3–5 MB DEX) | **Excellent** — high-level safe OpenPGP API, RFC 9580/4880, policy validation (blocks revoked/expired keys), zero OpenKeychain dependency |
| OpenPGP (alt) | Sequoia-PGP | Active | LGPL-2.0+ | Active | Rust NDK `.so` | Harder to integrate — no official Android Maven AAR |
| OpenPGP (alt) | Raw BouncyCastle `bcpg-jdk18on` | `1.87` | MIT-like | Very active | Pure JVM | Error-prone low-level API; PGPainless wraps it safely |

## 4. Recommended Choice & Rationale

**Choice: `org.eclipse.angus:angus-mail:2.0.5` (IMAP/SMTP) + `rs.ltt.jmap:jmap-client:0.9.0` (JMAP, P1) + `net.openid:appauth:0.11.1` (OAuth2) + `org.pgpainless:pgpainless-core:2.0.5` (built-in OpenPGP & Autocrypt Level 1).**

Why:
1. **Zero external key managers:** PGPainless generates, imports, exports, encrypts, decrypts, and verifies OpenPGP keys entirely in-process. Private keys are stored in the SQLCipher-encrypted database protected by Android Keystore — **OpenKeychain is never required or requested**.
2. **Clean licensing:** Apache-2.0 + EPL-2.0 (weak copyleft, compatible with GPL-3.0, AGPL-3.0, and Apache-2.0 distribution).
3. **Zero native `.so` bloat:** Entire Email + OpenPGP + JMAP stack is pure JVM/Kotlin.
4. **Full email fidelity inside a chat app:** Conversations are threaded using `References`/`In-Reply-To`/normalized `Subject` (JWZ-style). Tapping a message reveals normal email details: Subject, From/To/Cc/Bcc, HTML/plaintext toggle (sanitized HTML with remote images **blocked by default**), attachment download, PGP signature/encryption status, and raw headers.

## 5. Relationship to Delta Chat Module

See `docs/research/deltachat.md` Section 5. `:protocol:email` and `:protocol:deltachat` are strictly separate modules with separate account stores and sync loops so they cannot corrupt each other's IMAP folder flags or Autocrypt state. Both can link to the same `Person` in BirMessenger.

## 6. Self-Contained Compliance & Security Notes

- **OAuth2 via Custom Tabs only:** Allowed system component; never embed passwords or Google/Microsoft login pages in a WebView. Redirect URI uses app-claimed custom scheme (`com.birmessenger.app:/oauth2redirect`).
- **Safe HTML rendering:** Strip scripts, tracking pixels, and inline event handlers before display; block external image/CSS loads until user taps "Load remote images" (per-message or per-sender).
- **Autocrypt Level 1:** Automatically attach `Autocrypt` headers on outgoing mail (when user enables Autocrypt for that account), parse incoming `Autocrypt` & `Autocrypt-Gossip` headers, prefer encrypted replies when peer's `prefer-encrypt=mutual`, and **never silently downgrade** an established OpenPGP thread to plaintext!
- **TLS verification:** Default to implicit TLS (IMAP 993, SMTP 465) with `STARTTLS` fallback (587) only when explicitly chosen; always verify hostname & certificate chain.

## 7. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Angus Mail `IDLE` socket stalls on NAT / carrier change | Dedicated `IDLE` watchdog re-issuing `NOOP`/`IDLE` every ~12–24 min + `NetworkCallback` forced reconnect + `WorkManager` periodic delta sync (`CONDSTORE`/`QRESYNC`) fallback |
| BouncyCastle provider name collision with Android's stripped built-in `"BC"` provider | Register/use PGPainless lightweight BC API or insert `BouncyCastleProvider` explicitly without replacing Android's provider |
| Large IMAP attachments or mailboxes exhausting RAM | Stream MIME bodies to disk cache; fetch envelope/headers first, lazy-load bodies/attachments |
| OAuth2 provider client registration requirements (e.g. Google/Microsoft) | Document user-supplied/BYO OAuth client ID option alongside public app configs; keep IMAP/SMTP password + app-password auth first-class |
