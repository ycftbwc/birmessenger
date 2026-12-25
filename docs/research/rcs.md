# RCS Research

> Research snapshot: **2026-12-25**. Outcome: **MARKED `Won't (for now)`**.

## 1. Question Investigated

Can a legitimate, unprivileged, self-contained third-party Android app (suitable for F-Droid, with NO Google Messages dependency, NO root/LSPosed hooks, and NO Play Integrity spoofing) send and receive person-to-person **RCS (Rich Communication Services)** messages on Android today (late 2026)?

## 2. Technical & Legal Findings (Verified Dec 2026, Android 16 / 17 QPR2)

### A. No Public Android SDK & No "Default RCS App" Role
- Unlike SMS/MMS (`RoleManager.ROLE_SMS`), Android defines **NO `ROLE_RCS`** or equivalent default-RCS handler role for third-party apps.
- Google has **never released a public Android SDK** for person-to-person RCS messaging. The only developer-facing RCS product is **RCS Business Messaging (RBM)** — a server-side enterprise B2C API requiring carrier/Google business onboarding, completely unsuitable for P2P consumer chat.

### B. AOSP Platform APIs Are Locked to System / Carrier-Signed Apps
Every RCS-related class in `android.telephony.ims` is inaccessible to normal third-party apps:

| API / Permission | Access Level | Barrier for Third-Party Apps |
| --- | --- | --- |
| `ImsRcsManager` | `@SystemApi` | Hidden / system-privileged apps only |
| `RcsUceAdapter` | `@SystemApi` + `ACCESS_RCS_USER_CAPABILITY_EXCHANGE` | Requires carrier privileges / privileged system signature |
| `SipDelegateManager` / `PERFORM_IMS_SINGLE_REGISTRATION` | Signature / privileged | Requires **device-level carrier certification** and `PERFORM_IMS_SINGLE_REGISTRATION` permission |

### C. Google Jibe Server-Side Gatekeeping
- Most global carriers outsource RCS backend infrastructure to **Google Jibe**.
- Google Jibe performs strict client/attestation checks and accepts connections **only from Google-authorized clients** (Google Messages, Samsung Messages where supported, and Apple Messages via carrier UP interconnects).
- Unofficial reverse-engineering or spoofing Google Messages' attestation/Play Integrity credentials violates Terms of Service, breaks constantly, fails F-Droid standards, and violates BirMessenger's hard constraints (no bypassing access controls or anti-bot/attestation gates).

### D. Regulatory & GSMA Universal Profile Status (Late 2026)
- **GSMA Universal Profile 3.0 / `RCC.71 v4.0`:** Adds MLS-based cross-platform E2EE direction and early notes regarding future 3rd-party interfaces, but **no open carrier/OS P2P API is live or available to unprivileged Android apps** as of December 2026.
- **EU DMA & Regulator Complaints:** Community petitions and regulatory complaints (e.g., Sailfish OS / independent OS complaints in 2026 regarding Google Jibe lock-in) have **not** produced an open third-party RCS client API on Android.

## 3. Decision

**Mark RCS as `Won't (for now)` in `docs/FEATURE_MATRIX.md`.**

BirMessenger will:
- **NOT** integrate, wrap, or automate Google Messages (violates the self-contained rule).
- **NOT** attempt root/LSPosed hooks, notification-listener scraping hacks, or spoofed Jibe/Play Integrity clients.
- **NOT** create dead placeholder UI tabs for RCS.
- Keep the plugin-style `:core:protocol-api` architecture clean so a `:protocol:rcs` module can be added later **if and when** Android, carriers, or regulators ship a legal, open, self-contained P2P RCS API.

## 4. Practical Fallback for Users

Users wanting rich encrypted messaging with contacts who only otherwise use SMS/RCS can add those contacts on Matrix, XMPP, Delta Chat, Email/OpenPGP, or encrypted SMS (SMSecure v3) — and rely on BirMessenger's built-in SMS/MMS as universal cellular fallback.

## 5. References Verified
- `neilobremski/a8s-android` — `RCS_RESEARCH.md` (May 2026)
- Android Developers: `RcsUceAdapter` & `source.android.com/docs/core/connect/ims-single-registration`
- GrapheneOS & Sailfish OS 2026 discussions on `PERFORM_IMS_SINGLE_REGISTRATION` and Google Jibe exclusivity
- GSMA `RCC.71 v4.0` (2026)
