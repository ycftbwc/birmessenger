# TASK: Multi-Protocol Messenger for Android

## 1. Goal

Build a native Android messaging app that lets the user chat with everyone from
ONE app. It unifies several open chat/communication protocols in one fast,
polished, maintainable client. The user manages several "identities", each with
their own protocol accounts, and organizes contacts themselves, deciding which
protocols each person is reached on and in what order.

**Self-contained rule (applies to everything):** the user must never need to
install another app to use any supported protocol. Every protocol client, crypto
implementation, call stack, and background-connection mechanism ships inside
this app. The reference clients named below (Element, Conversations, Linphone,
...) are for studying features only, never runtime dependencies. Only Android
system components may be used (browser/Custom Tabs for OAuth, file picker,
camera, share sheet, contacts, Telecom framework, default-SMS role). If any
feature would unavoidably require another app, don't build it that way: mark it
in the feature matrix with the reason and tell me in the final report.

The app has NO backend server of ours and NO app-level user ID or discovery
system. Everything runs on-device and talks directly to existing protocol
servers/networks. Nothing requires the other side to have this app: the user
simply stores the protocol-native addresses of each person (JID, MXID, email,
IRC nick@network, SIP URI, phone number, Mumble server/user, ...).

## 2. Before you write any code

Do these in order:

1. Read `/home/user/agentcontext/AGENTS.md` and follow it. Where it conflicts
   with this file, stop and ask me.
2. The project name is the name of the directory this TASK.md is in.
3. Research deeply using your Keenable Search skill. For each protocol, find:
   the current spec and extensions, the best actively maintained client
   libraries that can be embedded in an Android app (prefer reusing a mature
   library or core over reimplementing a protocol; check licenses for
   compatibility with embedding), and the most feature-complete modern clients
   to use as feature references (see section 5).
4. Write your findings to `docs/research/` (one file per protocol: libraries
   considered, license, maintenance status, Android suitability, choice and
   why).
5. Write `docs/ARCHITECTURE.md` and `docs/FEATURE_MATRIX.md` (see sections 6 and
   5).
6. Send me ONE consolidated message with every question, every tool or package
   you need installed, and every decision that needs my input (e.g. license,
   minSdk, repo visibility, APK size tradeoffs). Wait for my answers, then start
   implementation. This is the ONLY planned check-in (see section 8).

## 3. Hard constraints (environment)

- Do NOT install packages with pacman or any other system package manager. If
  you need something installed, include it in the consolidated message from step
  2.6.
- Do NOT build or run Gradle/Android builds on my local machine. Compile and
  test ONLY through GitHub Actions. Set up CI first, and iterate by pushing and
  reading the CI logs. Because you can't build locally, keep changes small,
  commit often, and keep the CI green.
- Create a new GitHub repository named after the project directory. Don't commit
  secrets, keystores, or credentials. Use GitHub Actions secrets for signing,
  and tell me in the final report which ones to set.
- CI should at minimum: build debug and release APKs, run unit tests and
  lint/static analysis, and upload the APKs as artifacts.

## 4. Product concept

### 4.1 Identities (multiple profiles)

- The user can create multiple identities (e.g. "Work", "Friends", "Family").
  Each identity has its own display name, avatar, set of protocol accounts,
  contacts, and settings, and is isolated from the others by default.
- Identities and their protocol accounts can be created, edited, and deleted at
  any time.

### 4.2 People, grouping and prioritization

There is no central or shared ID. The user builds their own address book:

- **Person**: one real-world contact within an identity. A person holds any
  number of protocol addresses (e.g. a Matrix ID, an XMPP JID, an email, a phone
  number, an IRC nick on a given network, a SIP URI). Addresses can be added,
  edited, removed, or reordered at any time.
- **Protocol priority per person**: the user manually orders the
  protocols/addresses for each person (e.g. "Matrix first, then XMPP, then
  email, then SMS"). The top entry is the default for new messages and calls.
  The user can override the choice per conversation or per message.
- **Fallback rules (optional per person)**: if the preferred protocol is
  unavailable (account offline, send failure, no E2EE possible), the app
  suggests or, if the user enabled it, automatically uses the next one in the
  list. Never silently downgrade encryption without telling the user.
- **Groups/tags**: the user can group people however they like (e.g. "Family",
  "Close friends", "Work", "Gaming"). A group can define a default protocol
  priority that its members inherit unless overridden on the person.
- **Unified person view**: each person gets one combined conversation view
  across all their protocols, with a small per-message protocol/encryption
  badge, plus a toggle to view per-protocol threads separately. Decide the exact
  data model in `docs/ARCHITECTURE.md` (a person-level aggregate over
  protocol-level conversations, so protocol-specific history is never lost or
  merged destructively).
- Group chats, channels, rooms, and other multi-party conversations stay
  protocol-native; they can be pinned, tagged, and prioritized within the
  unified inbox but are not merged across protocols.
- Convenience: create a person from an incoming message of an unknown address
  ("add to existing person" or "new person"), manual merge/split of people, and
  optional import from Android contacts (permission-gated, local only).
- Nothing about this is shared with anyone. It is all local, encrypted at rest,
  and exportable/importable as a local backup file.

## 5. Protocols and scope

Goal: as close to full feature parity as is realistic with the best clients of
each protocol, all running inside this one app. Because "every feature" is
unbounded, build `docs/FEATURE_MATRIX.md` first: a table of features per
protocol with status and priority (P0 = core, P1 = important, P2 = nice to have,
Won't = not feasible, with reason), using the reference clients below. Implement
in priority order and keep the matrix updated.

| Protocol   | Reference to study (feature reference only)                                                                                                                | Notes                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| ---------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| IRC        | IRCv3 (all ratified/widely supported specs: SASL, message-tags, server-time, chathistory, read-marker, account-tag, typing, reply, react, multiline, etc.) | First-class support for bouncers such as soju or ZNC (multi-network, BOUNCER extensions, history playback). The bouncer is a server the user connects to, not an app to install. TLS by default.                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| XMPP       | Monocles Chat, Conversations, Dino                                                                                                                         | Modern XEPs: OMEMO, MAM, Carbons, HTTP Upload, Stream Management, MUC (incl. channels), reactions, replies, message retraction/correction, Jingle (audio/video calls, file transfer), MUJI, etc. Follow the XMPP Compliance Suites.                                                                                                                                                                                                                                                                                                                                                                                                |
| Matrix     | Element X, FluffyChat                                                                                                                                      | Embed matrix-rust-sdk (Sliding Sync, E2EE, cross-signing, key backup, spaces, threads, replies, reactions, VoIP/MatrixRTC). Calls must work in-app, with no external Element Call or Jitsi app.                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| Delta Chat | Delta Chat core (Rust)                                                                                                                                     | Embed the official core (JSON-RPC) inside the app rather than reimplementing it or requiring the Delta Chat app. Autocrypt/chatmail, key verification, groups, webxdc if feasible. Explain in the docs how it overlaps with and stays distinct from the Email module.                                                                                                                                                                                                                                                                                                                                                              |
| Email      | K-9/Thunderbird for Android, FairEmail                                                                                                                     | IMAP (IDLE, CONDSTORE/QRESYNC), SMTP, OAuth2 (via system browser/Custom Tabs), JMAP if feasible, built-in PGP (Autocrypt/OpenPGP) using an embedded library, with no OpenKeychain or other key-manager app required. Threading. Present email as conversations without losing normal-email capability.                                                                                                                                                                                                                                                                                                                             |
| SIP        | Linphone                                                                                                                                                   | Embed a mature SIP stack. Audio/video calls, SIP MESSAGE, TLS/SRTP, ZRTP, push-friendly design, Android Telecom framework integration. No separate softphone or dialer app.                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| SMS        | Default SMS app role                                                                                                                                       | The app itself becomes a full SMS/MMS client when the user grants the default-SMS role. For encrypted SMS: do NOT depend on another encrypted-SMS app. Research the encrypted-SMS apps on F-Droid and existing schemes (key exchange over SMS, session crypto, wire format, licensing) and implement end-to-end encrypted SMS inside this app, reusing or adapting their code where licenses allow, or designing a compatible scheme. Document the wire format, interop with existing apps, and the limits (e.g. encryption only works when both sides run a compatible implementation; otherwise plain SMS with a clear warning). |
| RCS        | Google Messages                                                                                                                                            | Research whether third-party apps can legitimately use RCS on Android today without Google Messages or other apps. If there is no supported, legal, self-contained API, document why, mark it "Won't (for now)", and do not hack around it or require another app.                                                                                                                                                                                                                                                                                                                                                                 |
| Mumble     | Mumla / Humla                                                                                                                                              | Modern Mumble protocol features, implemented in-app: Opus, TLS auth with certificates, channels, text chat, positional audio if feasible, push-to-talk/voice activation.                                                                                                                                                                                                                                                                                                                                                                                                                                                           |

## 6. Architecture and code quality

- Kotlin, Jetpack Compose, Material 3, coroutines/Flow, a clear layered
  architecture (UI -> domain -> data), and dependency injection. Use the current
  stable versions of the Android toolchain and libraries and verify versions via
  search; don't guess.
- A protocol-agnostic domain model (identity, account, person, group, address,
  conversation, message, attachment, call, presence) and a plugin-style protocol
  interface, so each protocol lives in its own module and can be added or
  removed without touching the others. Protocol-specific capabilities (e.g. IRC
  channel modes, Matrix spaces) must still be reachable and not flattened away
  by the common model.
- Multi-module Gradle project with a version catalog. Local database (Room or
  similar) with encryption at rest. Android Keystore for secrets.
- Native libraries (Rust cores, SIP stack, Opus, etc.) ship inside the APK. Use
  ABI splits or an equivalent strategy to keep download size reasonable, and
  record the size tradeoff in `docs/DECISIONS.md`.
- Reliable background connectivity with NO companion app required: the app keeps
  its own battery-friendly connections (foreground service where needed,
  adaptive keepalives, Doze/standby-aware, WorkManager fallbacks). UnifiedPush
  may be supported as an optional enhancement, but nothing may depend on it, on
  FCM, or on Google Play Services, so the app works out of the box and stays
  suitable for F-Droid. Document the battery/reliability tradeoffs per protocol.
- Maintainability: documented modules, meaningful tests (unit tests for protocol
  logic and for the person/priority/fallback logic, plus UI tests where
  practical), consistent formatting (ktlint/detekt), no dead code, small commits
  with clear messages, `README.md` and `CONTRIBUTING.md`.
- Security: secure defaults (TLS verification, E2EE on by default where the
  protocol supports it, no telemetry, no analytics), a threat model section in
  the docs.

## 7. Design and UX

The app should feel solid, fast, and trustworthy:

- Unified inbox across protocols and identities, with filters by identity,
  group, and protocol, and a clear but unobtrusive protocol/encryption indicator
  per conversation and message.
- Fast, low-friction organization: drag-to-reorder protocol priority, quick
  group assignment, and pinning.
- Smooth, native-feeling Compose UI: no jank, instant local search, optimistic
  sending, proper empty/error/offline states, skeleton loading rather than
  spinners.
- Material 3 with dynamic color, light/dark themes, a coherent design system
  (typography, spacing, iconography), accessibility (TalkBack, font scaling,
  contrast), and localization-ready strings.
- Shared features across protocols where possible (media, voice messages,
  reactions, replies, search, notifications with inline reply, per-conversation
  settings).
- Onboarding is in-app only: adding an account of any protocol is a guided flow
  inside the app, with no "go install X first" steps.

## 8. Working method (autonomous, single run)

After I answer the consolidated message from step 2.6, work through ALL
milestones in one continuous run WITHOUT stopping to ask for approval,
confirmation, or feedback between milestones. Do not send per-milestone
summaries or wait for a reply. Only stop if you are truly blocked by something
only I can provide (e.g. a credential or a required install), and then ask one
precise question.

Milestones, executed back to back:

- M0: research, docs, CI skeleton
- M1: app shell, identity model, DB, design system, own background-connection
  service
- M2: person/group/priority model and unified inbox UI (with a fake/test
  protocol provider so it can be tested before real protocols exist)
- M3: first protocols end-to-end (propose order, probably Matrix and XMPP, since
  good libraries exist)
- M4: remaining protocols (including in-app SMS/MMS and encrypted SMS)
- M5: polish, accessibility, backup/export, release pipeline

Rules:

- Each milestone must end with a green CI run before the next begins. Keep the
  feature matrix and docs updated as you go, and commit/push continuously.
- Prefer a working vertical slice per protocol (login -> send/receive text ->
  E2EE -> media) before widening features.
- If a requirement is infeasible, legally problematic, or too large, or would
  force the user to install another app, don't silently drop or fake it. Write
  it in the feature matrix with the reason, and include it in the final report.
- Don't invent library APIs or version numbers: verify against docs/source via
  search.
- For decisions that are not clearly mine (licensing and branding were covered
  in the upfront message), make a reasonable choice, record it in
  `docs/DECISIONS.md`, and keep going.

## 9. Definition of done (overall)

- CI green: builds, tests, lint.
- Feature matrix and docs match the actual state of the code.
- Installable signed release APK produced by CI.
- Every supported protocol works with only this app installed.
- ONE final report at the very end: what works / what doesn't / what was
  descoped and why / which GitHub secrets I need to set / what's next.
