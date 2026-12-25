# Contributing to BirMessenger

## Ground Rules
1. **Self-contained only:** Never introduce a runtime dependency on another user-installed app, Google Play Services, FCM, analytics, or telemetry.
2. **Never silently downgrade encryption:** Always preserve `SecurityLevel` ordering (`E2EE_VERIFIED > E2EE_UNVERIFIED > TRANSPORT_TLS > PLAINTEXT`).
3. **Module isolation:** Protocol modules (`:protocol:*`) depend only on `:core:*` contracts — never on sibling protocols or `:feature:*`.
4. **No secrets in git:** Never commit keystores, credentials, tokens, or personal data.

## Code Style & Checks
- Kotlin 4-space indentation, `max_line_length = 120` (see `.editorconfig`).
- Formatted with `ktlint` (`./gradlew ktlintCheck`) and statically checked with `detekt` (`./gradlew detekt`).
- Unit tests required for all domain logic, parsers, crypto framing, and priority/fallback rules (`./gradlew testDebugUnitTest`).
- Android Lint runs on every CI push (`./gradlew :app:lintDebug`).

## Branch & Commit Style
- Small, focused commits using Conventional Commits (`feat:`, `fix:`, `docs:`, `test:`, `chore:`, `ci:`).
- Keep `docs/FEATURE_MATRIX.md` accurate as features land.
