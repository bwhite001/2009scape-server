# Plan 001: SQLiteProvider releases its lock and connection even when a query throws

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `plans/README.md`.
>
> **Drift check (run first)**: from the repo root,
> `git diff --stat 468031b2f..HEAD -- Server/src/main/core/integrations/sqlite/SQLiteProvider.kt`
> If that file changed since this plan was written, compare the "Current state"
> excerpt below against the live code before proceeding; on a mismatch, treat
> it as a STOP condition.

## Status

- **Priority**: P1
- **Effort**: S
- **Risk**: LOW
- **Depends on**: none
- **Category**: bug
- **Planned at**: commit `468031b2f`, 2026-07-11

## Why this matters

`SQLiteProvider.run()` is the single funnel for every SQLite database call in
the server: the Grand Exchange (`GEDB`), player monitoring (`PlayerMonitor`),
stats (`PlayerStatsCounter`), and Grafana logging all route through it. It
acquires a lock, runs a caller-supplied closure, then unlocks — but the unlock
and connection-close happen on the happy path only, with **no `try/finally`**.
If the closure throws (a malformed row, a closed DB, a constraint violation),
the lock is never released and the connection never closed. Every subsequent DB
call then blocks for 10 seconds, then proceeds *without* the lock, then throws
`IllegalMonitorStateException` when it calls `unlock()` on a lock it does not
own. For the GE this means the economy stops permanently until a restart. The
`tryLock(...)` return value is also discarded, so a genuine 10s timeout falls
through into the same unsafe path.

## Current state

- `Server/src/main/core/integrations/sqlite/SQLiteProvider.kt` — the shared
  SQLite access wrapper. Two methods have the bug: `run()` (lines 61–74) and
  `connect()` (lines 76–89).

Excerpt as it exists today (`SQLiteProvider.kt:61-89`):

```kotlin
    fun run (closure: (conn: Connection) -> Unit) {
        dbRunLock.tryLock(10000L, TimeUnit.MILLISECONDS)

        connectionRefs++
        val con = connect()
        closure.invoke(con)
        connectionRefs--

        if(connectionRefs == 0) {
            con.close()
        }

        dbRunLock.unlock()
    }

    private fun connect(): Connection
    {
        obtainConnectionLock.tryLock(10000L, TimeUnit.MILLISECONDS)

        if (connection == null || connection!!.isClosed)
        {
            val ds = SQLiteDataSource()
            ds.url = "jdbc:sqlite:$sqlitePath"
            connection = ds.connection
        }

        obtainConnectionLock.unlock()
        return connection!!
    }
```

Relevant field declarations (`SQLiteProvider.kt:16-21`): `connection`,
`connectionRefs`, `obtainConnectionLock`, `dbRunLock`, `sqlitePath`.

Repo conventions: existing code uses `core.api.log(this::class.java, Log.ERR, "...")`
for logging (already imported at the top of this file: `import core.api.log`
and `import core.tools.Log`). Match that for the timeout-failure log.

## Commands you will need

| Purpose   | Command (run from `Server/`)                              | Expected on success |
|-----------|-----------------------------------------------------------|---------------------|
| Single test | `./mvnw test -Dtest=SQLiteProviderLockTests`            | build success, tests pass |
| Full verify | `./mvnw verify`                                         | BUILD SUCCESS (tests + detekt) |
| Detekt only | `./mvnw antrun:run@detekt`                              | BUILD SUCCESS, no issues |

(`./mvnw` is the bundled Maven wrapper in `Server/`. Do NOT use a system `mvn`.)

## Scope

**In scope** (the only files you should modify/create):
- `Server/src/main/core/integrations/sqlite/SQLiteProvider.kt`
- `Server/src/test/kotlin/core/integrations/sqlite/SQLiteProviderLockTests.kt` (create)

**Out of scope** (do NOT touch):
- Any caller of `run()` (`GEDB.kt`, `PlayerMonitor.kt`, `PlayerStatsCounter.kt`,
  `Grafana.kt`) — the fix is entirely inside `SQLiteProvider`; callers must not
  change behavior.
- The `runAsync`, `initTables`, `pruneOldData` methods — leave as-is (they call
  `run`, so they inherit the fix).

## Git workflow

- Branch: `advisor/001-sqlite-lock-leak`
- Commit style: conventional commits, matching `git log` (e.g.
  `fix(sqlite): release run() lock and connection in finally so a throwing query can't deadlock the GE`).
- Do NOT push or open a merge request unless the operator instructs it.

## Steps

### Step 1: Wrap `run()` body in try/finally and honor the tryLock result

Rewrite `run()` so that:
- The `tryLock(...)` boolean return is captured; if it is `false`, log an error
  via `log(this::class.java, Log.ERR, "...")` and `return` without touching the
  lock (you never acquired it, so you must not unlock it).
- Everything after a successful lock acquisition (`connectionRefs++` through the
  conditional `con.close()`) runs inside `try`, and `connectionRefs--` +
  `con.close()`-when-zero + `dbRunLock.unlock()` run inside `finally`.

Target shape:

```kotlin
    fun run (closure: (conn: Connection) -> Unit) {
        if (!dbRunLock.tryLock(10000L, TimeUnit.MILLISECONDS)) {
            log(this::class.java, Log.ERR, "Timed out (10s) acquiring dbRunLock; skipping DB operation.")
            return
        }
        try {
            connectionRefs++
            val con = connect()
            try {
                closure.invoke(con)
            } finally {
                connectionRefs--
                if (connectionRefs == 0) con.close()
            }
        } finally {
            dbRunLock.unlock()
        }
    }
```

**Verify**: `./mvnw verify` (from `Server/`) → BUILD SUCCESS.

### Step 2: Apply the same fix to `connect()`

Honor `obtainConnectionLock.tryLock(...)`'s return and release it in `finally`:

```kotlin
    private fun connect(): Connection {
        if (!obtainConnectionLock.tryLock(10000L, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException("Timed out (10s) acquiring obtainConnectionLock.")
        }
        try {
            if (connection == null || connection!!.isClosed) {
                val ds = SQLiteDataSource()
                ds.url = "jdbc:sqlite:$sqlitePath"
                connection = ds.connection
            }
            return connection!!
        } finally {
            obtainConnectionLock.unlock()
        }
    }
```

(`connect()` must return a `Connection`, so on timeout it throws — which the
now-safe `run()` will catch in its outer `finally` and unlock cleanly.)

**Verify**: `./mvnw verify` (from `Server/`) → BUILD SUCCESS.

### Step 3: Add a regression test

Create `Server/src/test/kotlin/core/integrations/sqlite/SQLiteProviderLockTests.kt`.
The test proves a throwing closure does not wedge the lock: after a closure
throws, a second `run {}` must still complete promptly.

```kotlin
package core.integrations.sqlite

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.io.File
import java.time.Duration

class SQLiteProviderLockTests {

    private fun newProvider(): SQLiteProvider {
        val tmp = File.createTempFile("sqliteprovider-test", ".db")
        tmp.deleteOnExit()
        // initTables() sets the internal sqlitePath even when no tables are expected.
        return SQLiteProvider(tmp.absolutePath).apply { initTables() }
    }

    @Test
    fun throwingClosureDoesNotWedgeTheLock() {
        val provider = newProvider()

        // A closure that throws must not leave dbRunLock held.
        runCatching { provider.run { throw RuntimeException("boom") } }

        // If the lock leaked, this would block 10s then throw IllegalMonitorStateException.
        assertTimeoutPreemptively(Duration.ofSeconds(3)) {
            var ran = false
            provider.run { conn ->
                conn.prepareStatement("SELECT 1").executeQuery()
                ran = true
            }
            Assertions.assertTrue(ran, "second run() closure should execute")
        }
    }
}
```

**Verify**: `./mvnw test -Dtest=SQLiteProviderLockTests` (from `Server/`) →
the test passes. Then confirm it actually guards the fix: temporarily revert
Step 1 (restore the original `run()`), re-run — the test should FAIL (time out).
Restore the fix afterward.

## Test plan

- New file `SQLiteProviderLockTests.kt` with `throwingClosureDoesNotWedgeTheLock`:
  a throwing closure followed by a normal `run` that must complete inside 3s.
- Structural pattern: JUnit 5 `@Test` + `Assertions`, matching
  `Server/src/test/kotlin/core/game/node/entity/skill/SkillsTests.kt`. This test
  needs no `TestUtils.preTestSetup()` — `SQLiteProvider` is standalone.
- Verification: `./mvnw test -Dtest=SQLiteProviderLockTests` → 1 test passes.

## Done criteria

ALL must hold:

- [ ] `./mvnw verify` (from `Server/`) exits 0 (tests + detekt pass).
- [ ] `SQLiteProviderLockTests` exists and passes; it fails if Step 1's fix is reverted.
- [ ] `run()` and `connect()` both release their locks in a `finally` block and
      both honor the `tryLock` boolean return (`grep -n "finally" SQLiteProvider.kt`
      shows at least two new `finally` blocks).
- [ ] No files outside the in-scope list are modified (`git status`).
- [ ] `plans/README.md` status row for 001 updated.

## STOP conditions

Stop and report (do not improvise) if:

- The `run()`/`connect()` code doesn't match the "Current state" excerpt (drift).
- `SQLiteProvider(tmp.absolutePath).apply { initTables() }` throws in the test —
  the provider's construction/initialization contract differs from this plan's
  assumption; report the actual constructor/init requirements.
- detekt fails on the new code with a rule you cannot satisfy without changing
  unrelated config.

## Maintenance notes

- The `connectionRefs` counter assumes single-provider reentrancy; this fix
  preserves that (decrement always runs). If reentrant `run` calls are ever
  added, revisit the close-at-zero logic.
- Reviewer should confirm no caller relied on the previous swallow-and-continue
  behavior (they did not — callers pass side-effecting closures and ignore the
  return).
- Related: plan 002 hardens the GE worker thread that is the most frequent
  caller of this path.
