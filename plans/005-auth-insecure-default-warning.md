# Plan 005: Warn loudly on auth-disabled startup and align the insecure source default

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `plans/README.md`.
>
> **Drift check (run first)**: from the repo root,
> `git diff --stat 468031b2f..HEAD -- Server/src/main/core/auth/Auth.kt Server/src/main/core/ServerConstants.kt`
> If either changed since this plan was written, compare the "Current state"
> excerpts below against the live code before proceeding; on a mismatch, treat
> it as a STOP condition.

## Status

- **Priority**: P2
- **Effort**: S
- **Risk**: LOW
- **Depends on**: none
- **Category**: security
- **Planned at**: commit `468031b2f`, 2026-07-11

## Why this matters

When `use_auth = false`, the server uses `DevelopmentAuthenticator`, which
auto-creates any unknown username and returns `AuthResponse.Success` with **no
password check** — a total authentication bypass. If `NOAUTH_DEFAULT_ADMIN` is
also on, every such account is granted administrator rights (item spawning,
admin commands). This is the correct, intended behavior for local/LAN/dev use.
The risk is an operator running this configuration on a **public** interface
without realizing it — and there is currently no startup signal warning them.

Two concrete, non-breaking changes: (1) emit a loud, unmissable startup warning
whenever authentication is disabled, so the mode is never silent; (2) fix a
latent inconsistency — the source default `NOAUTH_DEFAULT_ADMIN = true`
contradicts the config parser, which defaults the same key to `false`
(`ServerConfigParser.kt:146`). Aligning the source default to `false` means the
insecure "admin for everyone" mode is only ever active when explicitly requested
in config, never by an accidental code path that skips the parser.

**This does not change behavior for a normal deployment**: any world that loads
a config file already gets the parser's defaults, and the shipped
`default.conf` sets both keys explicitly. The warning is a log line; the default
change only affects the no-config-parsed edge case.

## Current state

- `Server/src/main/core/ServerConstants.kt:18` — the source default:

  ```kotlin
  var NOAUTH_DEFAULT_ADMIN: Boolean = true
  ```

  (For reference, `USE_AUTH` source default is `false` at line 286; the config
  parser overrides both — `ServerConfigParser.kt:142,146` — defaulting
  `use_auth`→`true` and `noauth_default_admin`→`false` when a key is absent.)

- `Server/src/main/core/auth/Auth.kt` — selects the authenticator at startup.
  Called once from `GameWorld.configure()` (`GameWorld.kt:168`). Current body:

  ```kotlin
  object Auth {
      lateinit var authenticator: AuthProvider<*>
      lateinit var storageProvider: AccountStorageProvider

      fun configure() {
          storageProvider = if (ServerConstants.PERSIST_ACCOUNTS)
              SQLStorageProvider()
          else
              InMemoryStorageProvider()

          authenticator = if (ServerConstants.USE_AUTH)
              ProductionAuthenticator().also { it.configureFor(storageProvider) }
          else
              DevelopmentAuthenticator().also { it.configureFor(storageProvider) }
      }
  }
  ```

- Logging convention: use `core.api.log(<class>, Log.WARN, "...")` (see
  `SQLiteProvider.kt:3-4` for the imports `core.api.log` and `core.tools.Log`).

## Commands you will need

| Purpose   | Command (run from `Server/`)                       | Expected on success |
|-----------|----------------------------------------------------|---------------------|
| Auth tests | `./mvnw test -Dtest=DevelopmentAuthenticatorTests,ProductionAuthenticatorTests` | pass |
| Full verify | `./mvnw verify`                                  | BUILD SUCCESS (tests + detekt) |

(`./mvnw` is the bundled Maven wrapper in `Server/`. Do NOT use a system `mvn`.)

## Scope

**In scope** (the only files you should modify):
- `Server/src/main/core/ServerConstants.kt` — one default value (line 18).
- `Server/src/main/core/auth/Auth.kt` — add the warning in the dev branch.

**Out of scope** (do NOT touch):
- `DevelopmentAuthenticator.kt` — do not change the no-auth login logic itself;
  the dev path stays opt-in and functional. This plan only warns about it.
- `ServerConfigParser.kt` — its defaults are already safe; leave as-is.
- `Server/worldprops/default.conf` and any config file — do not change shipped
  config values here.
- Do NOT make the server refuse to start or refuse to bind — that would break
  legitimate LAN/dev use. A warning only.

## Git workflow

- Branch: `advisor/005-auth-insecure-default-warning`
- Commit style: conventional commits (e.g.
  `fix(auth): warn on auth-disabled startup and default NOAUTH_DEFAULT_ADMIN to false`).
- Do NOT push or open a merge request unless the operator instructs it.

## Steps

### Step 1: Align the insecure source default

In `Server/src/main/core/ServerConstants.kt:18`, change:

```kotlin
var NOAUTH_DEFAULT_ADMIN: Boolean = true
```

to:

```kotlin
var NOAUTH_DEFAULT_ADMIN: Boolean = false
```

This matches the config parser's own default (`ServerConfigParser.kt:146`), so
the value is unchanged for any real deployment and only safer in the
no-config-parsed path.

**Verify**: `./mvnw test -Dtest=DevelopmentAuthenticatorTests,ProductionAuthenticatorTests`
(from `Server/`) → pass. If a test hard-codes an expectation that new no-auth
accounts are admin, that is a STOP condition (report it — the test would be
encoding the insecure default).

### Step 2: Warn loudly when authentication is disabled

In `Server/src/main/core/auth/Auth.kt`, add a warning in the `else`
(no-auth / `DevelopmentAuthenticator`) branch. Add the imports
`import core.api.log` and `import core.tools.Log` at the top.

Target shape for the branch:

```kotlin
        authenticator = if (ServerConstants.USE_AUTH)
            ProductionAuthenticator().also { it.configureFor(storageProvider) }
        else {
            log(Auth::class.java, Log.WARN, "================ SECURITY WARNING ================")
            log(Auth::class.java, Log.WARN, "use_auth = false: authentication is DISABLED. Any client can log in as any username with any password.")
            if (ServerConstants.NOAUTH_DEFAULT_ADMIN)
                log(Auth::class.java, Log.WARN, "noauth_default_admin = true: new accounts are granted ADMINISTRATOR rights. Do NOT expose this server to an untrusted network.")
            log(Auth::class.java, Log.WARN, "=================================================")
            DevelopmentAuthenticator().also { it.configureFor(storageProvider) }
        }
```

**Verify**: `./mvnw verify` (from `Server/`) → BUILD SUCCESS.

### Step 3: Confirm the warning fires (manual, optional)

If you can run the server locally (from the repo root: `./run -q`, or via
`run-local.sh`), start it with the default LAN config (which has
`use_auth = false`) and confirm the "SECURITY WARNING" lines appear in the
startup log. This is optional — the build gate above is the required check.

## Test plan

- No new automated test is required: the change is a startup log warning plus a
  default-value alignment. The existing `DevelopmentAuthenticatorTests` and
  `ProductionAuthenticatorTests` guard that authenticator selection and account
  creation still behave correctly.
- You MAY add an assertion to `DevelopmentAuthenticatorTests` that a freshly
  created no-auth account does NOT get admin rights when `NOAUTH_DEFAULT_ADMIN`
  is false — only if it fits the existing test structure without new setup.
- Verification: `./mvnw verify` → BUILD SUCCESS; auth suites pass.

## Done criteria

ALL must hold:

- [ ] `ServerConstants.kt:18` reads `NOAUTH_DEFAULT_ADMIN: Boolean = false`.
- [ ] `Auth.kt` logs a `Log.WARN` security banner when `USE_AUTH` is false
      (`grep -n "SECURITY WARNING" Server/src/main/core/auth/Auth.kt` matches).
- [ ] `./mvnw verify` (from `Server/`) exits 0; auth suites pass.
- [ ] The server still starts and still allows no-auth login when
      `use_auth = false` (behavior unchanged — only a warning added).
- [ ] Only `ServerConstants.kt` and `Auth.kt` are modified (`git status`).
- [ ] `plans/README.md` status row for 005 updated.

## STOP conditions

Stop and report (do not improvise) if:

- Either file doesn't match the "Current state" excerpts (drift).
- An existing test asserts that no-auth accounts SHOULD be admin (would mean the
  insecure default is load-bearing somewhere — report before changing).
- `core.api.log` / `core.tools.Log` cannot be resolved from `Auth.kt` (report
  the available logging facility).
- Making this change appears to require touching `DevelopmentAuthenticator.kt`,
  `ServerConfigParser.kt`, or a config file (it should not).

## Maintenance notes

- This deliberately does NOT block startup or binding — the operator running a
  LAN/dev box (the documented primary use of this checkout) must remain able to
  run with `use_auth = false`. If upstream later wants a hard guard for public
  binding, that is a separate, larger change (detecting non-loopback bind).
- The shipped `Server/worldprops/default.conf` sets `use_auth = false` and
  `noauth_default_admin = true` intentionally for LAN play; those stay. This plan
  only ensures the mode announces itself and that the *code* default is safe.
- Reviewer should confirm the warning text names both `use_auth` and
  `noauth_default_admin` so an operator can act on it.
