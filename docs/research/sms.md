# SMS / MMS & Built-in Encrypted SMS Research

> Research snapshot: **2026-12-25**. Feature references are studied for parity only and are never runtime dependencies.

## 1. Protocol Overview & Android Default SMS Role (2026)

SMS/MMS provides universal fallback reachability over cellular networks with no internet requirement. To send, receive, and write SMS/MMS natively on Android, the app must qualify for and request the **Default SMS App role** (`RoleManager.ROLE_SMS` on API 29+, `Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT` on API 26–28). The user grants this role explicitly through Android's system prompt; BirMessenger cannot and does not silently seize it.

### Required Manifest Components for `ROLE_SMS`
1. `BroadcastReceiver` handling `android.provider.Telephony.SMS_DELIVER` (guarded by `BROADCAST_SMS`).
2. `BroadcastReceiver` handling `android.provider.Telephony.WAP_PUSH_DELIVER` for `application/vnd.wap.mms-message` (guarded by `BROADCAST_WAP_PUSH`).
3. `Activity` handling `ACTION_SEND` / `ACTION_SENDTO` for `sms:`, `smsto:`, `mms:`, `mmsto:`.
4. `Service` handling `android.intent.action.RESPOND_VIA_MESSAGE` (guarded by `SEND_RESPOND_VIA_MESSAGE`).

Core platform APIs: `SmsManager` (multi-SIM `createForSubscriptionId`), `content://sms`, `content://mms`, `content://mms-sms/conversations`, delivery/sent status `PendingIntent`s.

## 2. Reference Clients & F-Droid Encrypted SMS Ecosystem

### Plain SMS / MMS References
- **Fossify Messages** (GPL-3.0, active fork of Simple SMS Messenger / Klinker `mmslib`).
- **QKSMS / QUIK** (GPL-3.0, clean Compose/Material UX reference for conversations, blocking, scheduling).

### Encrypted SMS Apps on F-Droid Studied
| App | Repo / Package | License | Maintenance Status (Dec 2026) | Key Exchange & Session Crypto | Wire Format & Transport | Interop & Limits |
| --- | --- | --- | --- | --- | --- | --- |
| **SMSecure** (active fork of Silence/TextSecure) | `jimvixx/ShortMessageSecure` (`org.jimvixx.smsecure`) | **GPL-3.0** | **Very active** (`v1.5.2` released `2026-12-18`, pushed `2026-12-19`, F-Droid) | Signal Protocol v3 (X3DH-style 2-way `KeyExchangeMessage` over SMS + Double Ratchet: Curve25519, AES-256-CBC, HMAC-SHA256) | **Standard text SMS** (GSM-7 safe Base64 without padding). **4-char `WirePrefix`** computed via 1,000 iterations of SHA-1 to identify `KEY_EXCHANGE`, `PREKEY_BUNDLE`, `SECURE_MESSAGE`, `END_SESSION` and resist cheap bulk carrier filtering. **Custom application-level multipart fragmentation** (`MultipartSmsTransportMessage`, `153`-char segments) so CDMA/carrier UDH bugs don't corrupt ciphertext | **Direct interop with F-Droid `SMSecure` v1.5.2 and legacy `Silence`!** Works across all GSM/CDMA/VoLTE carriers & iOS pass-through (unlike binary data SMS) |
| **Deku SMS** | `dekusms/DekuSMS-Android` (`com.afkanerd.deku`) | **GPL-3.0** | **Active** (`v0.79.0` released `2026-10-26`, pushed `2026-12-11`, F-Droid) | X25519 Diffie-Hellman handshake (~50 B key -> SK -> RK) + Double Ratchet (`smswithoutborders_libsignal-doubleratchet`) | **Binary data SMS** (`sendDataMessage` on custom port) for handshake/headers + **1 extra SMS segment per message** as header | Many carriers and iPhones **silently drop/mangle binary data SMS ports**; Deku's own README notes its custom structures are **Deku-only** |
| **Silence** | `SilenceIM/Silence` | GPL-3.0 | Unmaintained (~2019–2020) | Signal v3 (same lineage as SMSecure) | Same `WirePrefix` + `MultipartSmsTransportMessage` format | Superseded by **SMSecure** (`org.jimvixx.smsecure`) |

## 3. Candidate Libraries Comparison

| Role | Library | Verified Version | License | Maintenance Status (Dec 2026) | Android Suitability |
| --- | --- | --- | --- | --- | --- |
| MMS PDU / APN | **`FossifyOrg/mmslib`** (fork of Klinker `android-smsmms`) | `c3e678befd` (JitPack / vendored) | **Apache-2.0** | Active (`pushed 2026-10-09`) | **Excellent** — handles carrier APNs, MMS PDU encoding/decoding, group MMS, dual-SIM |
| Encrypted SMS Crypto | **`libsignal-protocol-java`** (or existing Double Ratchet engine shared with Smack OMEMO under GPL-3.0) + **SMSecure v3 wire codec** | Matches `smack-omemo-signal` transitive dep / clean Kotlin codec | **GPL-3.0** (if reusing libsignal/SMSecure code) | Active via SMSecure / Signal Java lineage | **Excellent** — zero extra native `.so`, reuses Curve25519/Double Ratchet already present for XMPP OMEMO |

## 4. Recommended Choice & Rationale

**Choice (Locked 2026-12-25): Native Android `SmsManager` + `FossifyOrg/mmslib` (Apache-2.0) for SMS/MMS, plus BOTH `SMSecure / Silence v3` (default, carrier-safe text SMS) AND `DekuSMS` (binary data SMS) engines inside `:protocol:sms`.**

Why SMSecure v3 over DekuSMS:
1. **Carrier survivability:** Standard text SMS (Base64 + 4-char `WirePrefix` + app-level 153-char fragmentation) survives real-world GSM, VoLTE, MVNO, and international SMS gateways far more reliably than binary data SMS ports.
2. **Real ecosystem interop:** Interoperates directly with **SMSecure v1.5.2** (actively maintained on F-Droid as of Dec 2026) and legacy **Silence** installs — not an invented incompatible island.
3. **Zero external app dependency:** Everything (key generation, handshake, session ratchet, multipart reassembly, fingerprint verification) runs natively inside BirMessenger.
4. **Crypto reuse:** Shares Double Ratchet cryptographic primitives with XMPP OMEMO (no bloated second crypto stack).

*(License note: Project uses `GPL-3.0-or-later`, compatible with both SMSecure/Silence v3 and DekuSMS protocols and `libsignal-protocol-java`.)*

### Secondary Supported Format: DekuSMS Data-SMS
- Transport: `SmsManager.sendDataMessage` / `DATA_SMS_RECEIVED` broadcast receiver.
- Handshake & crypto: X25519 Diffie-Hellman key agreement -> Double Ratchet session.
- UX: Per-contact `SmsEncryptionFormat` selector (`AUTO_DETECT`, `SMSECURE_V3`, `DEKUSMS`, `PLAINTEXT_ONLY`) with clear UI caveat that some carriers and iPhones silently drop binary data SMS ports.

## 5. Documented Wire Format, Interop & Limitations

### Wire Format Summary (SMSecure / Silence v3)
1. **Prefix (`WirePrefix`, 4 Base64 chars):** Derived from `PREFIX_BYTES = 3` bytes after `HASH_ITERATIONS = 1000` SHA-1 iterations over the message type marker, uniquely tagging `KEY_EXCHANGE`, `PREKEY_BUNDLE`, `SECURE_MESSAGE`, and `END_SESSION`. Costly enough to discourage cheap bulk carrier filtering of encrypted SMS.
2. **Transport encoding:** Base64 without padding (strictly GSM-7 characters so SMS carriers allocate 160 chars/segment, 153 chars/multipart segment, instead of dropping to 70-char UCS-2).
3. **Application-level multipart framing (`MultipartSmsTransportMessage`):** Encodes identifier byte + `(index, count)` nibbles into the payload bytes before Base64 so fragmented ciphertexts are reliably reassembled in any arrival order even where carrier UDH fails.
4. **Key Exchange:** Explicit user-initiated or prompted 2-way `KeyExchangeMessage` (identity key + base key + ephemeral key, protobuf-encoded, prefixed with `KEY_EXCHANGE` `WirePrefix`). Users can compare **Safety Numbers / Identity Fingerprints** (QR or hex) to prevent MITM by cellular operators.
5. **Session Messages:** Double Ratchet ciphertext (Curve25519 + AES-256-CBC + HMAC-SHA256) with forward secrecy and post-compromise security per SMS exchange.
6. **MMS Attachments:** Plaintext MMS via `mmslib` unless encrypted explicitly (in M4, encrypted SMS covers text first; encrypted MMS is P2).

### Known Limitations (Must Be Surfaced Clearly in UI)
- **Both sides must run a compatible app** (BirMessenger, SMSecure v1.5.2, or Silence). Plain SMS peers cannot decrypt messages.
- **Never silent downgrade:** If a contact has an active encrypted SMS session and the user tries to send plain SMS (or fallback to SMS from Matrix/XMPP), BirMessenger shows an **explicit unencrypted-SMS warning + confirmation**, never sending plaintext silently.
- **Segment cost overhead:** Because of header + MAC + Base64 expansion, even a short encrypted SMS typically consumes **2–3 SMS segments** (billed by the user's carrier plan). Show a live segment counter inside the SMS composer!
- **Metadata is NOT hidden:** Cellular carriers and SMSCs ALWAYS see sender phone number, recipient phone number, timestamp, message size/segment count, and cell-tower location.
- **No encrypted delivery guarantees for out-of-order/dropped parts:** If a carrier drops one fragment of a multipart encrypted SMS, the message cannot decrypt until retried.
- **Non-default-SMS mode:** If the user declines `ROLE_SMS`, BirMessenger keeps SMS disabled (with a one-tap opt-in button) rather than breaking or partially faking SMS.

## 6. Key Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Dual-SIM routing mismatches | Store `subscriptionId` on every SMS conversation & `SendRequest`; let user pick SIM per person or per message |
| Carrier MMS APN quirks | Use `FossifyOrg/mmslib` battle-tested APN lookup + manual APN override in SMS settings |
| Accidental transmission of raw ciphertext to a non-SMSecure peer | Explicit per-contact session state machine (`PLAINTEXT` -> `HANDSHAKE_PENDING` -> `ENCRYPTED_UNVERIFIED` -> `ENCRYPTED_VERIFIED`) + prominent toggle & confirmation before initiating handshake |
| Telephony provider import performance | Import existing `content://sms` & `content://mms` threads lazily in paginated batches without blocking first launch |
