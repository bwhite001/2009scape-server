# Improve-Batch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Land the five vetted `improve` findings — the SQLite lock-leak fix, the Grand Exchange worker crash-guard, the JDBC CVE driver bumps, an account save/load characterization test, and an auth-disabled startup warning — as five independent, upstream-contributable commits.

**Architecture:** Each task is a self-contained change to the 2009Scape game server (`Server/`), landed on its own branch/commit. Tasks are ordered by leverage: the two "crashes the economy" robustness bugs first (Tasks 1–2), then the trivial security dependency bumps (Task 3), then the save-path safety net (Task 4), then the auth warning (Task 5). No task depends on another; they may be committed in any order, but this order is recommended.

**Tech Stack:** Kotlin 1.8.20 + Java, JDK 11, Maven via the bundled `./mvnw` wrapper, JUnit 5. SQLite/MySQL JDBC. Detekt static analysis (bound to `verify`).

## Global Constraints

- All Maven commands run **from the `Server/` directory** using the bundled wrapper `./mvnw` — never a system `mvn`. (`cd Server` first, or run `Server/mvnw` — but the working directory must be `Server/`.)
- Baseline commit for all "current state" excerpts: `468031b2f`. Before each task, run its drift check; on any mismatch with the excerpts below, STOP and report.
- New code must be **Kotlin** (project rule). Only touch existing Java when fixing existing Java (Task 1 touches `SQLiteProvider.kt` — Kotlin; no new Java).
- The one-command gate for every task is `./mvnw verify` (runs tests **and** detekt with `maxIssues: 0`) → must end in `BUILD SUCCESS`.
- Commit messages use **conventional commits** (matching `git log`: `fix(scope): …`, `chore(deps): …`, `test(scope): …`). **Do NOT** end commit messages with a `Co-authored-by: Copilot` trailer.
- Do **NOT** push or open a merge request unless the operator explicitly instructs it.
- Detailed per-finding reference plans live in `plans/001-*.md` … `plans/005-*.md`; this document is the execution sequence. Update the status table in `plans/README.md` as tasks complete.

---

### Task 1: SQLiteProvider releases its lock and connection even when a query throws

**Files:**
- Modify: `Server/src/main/core/integrations/sqlite/SQLiteProvider.kt:61-89`
- Test: `Server/src/test/kotlin/core/integrations/sqlite/SQLiteProviderLockTests.kt` (create)

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces: no new public API. `SQLiteProvider.run(closure)` and the private `connect()` keep their existing signatures; only their internal locking becomes exception-safe.

**Background (current state at `468031b2f`):** `run()` acquires `dbRunLock.tryLock(10000L, …)`, runs the closure, then decrements refs and unlocks — with **no `try/finally`**. If the closure throws, the lock is never released (permanent deadlock of every future DB call) and the connection never closed. The `tryLock` boolean return is discarded, so a real 10s timeout falls through and later calls `unlock()` on an unowned lock (`IllegalMonitorStateException`). `connect()` has the identical bug. `SQLiteProvider` is the single funnel for GE, PlayerMonitor, PlayerStatsCounter, and Grafana DB access. The class already imports `core.api.log` and `core.tools.Log`.

**Drift check:** `git diff --stat 468031b2f..HEAD -- Server/src/main/core/integrations/sqlite/SQLiteProvider.kt` → expect no output. If changed, re-read lines 61-89 and compare before proceeding.

- [ ] **Step 1: Write the failing regression test**

Create `Server/src/test/kotlin/core/integrations/sqlite/SQLiteProviderLockTests.kt`:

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

- [ ] **Step 2: Run the test to verify it FAILS**

Run (from `Server/`): `./mvnw test -Dtest=SQLiteProviderLockTests`
Expected: the test **fails** — the second `run()` times out (the throwing closure left `dbRunLock` held), surfacing as an assertion-timeout or `IllegalMonitorStateException`.

- [ ] **Step 3: Fix `run()` — try/finally + honor tryLock**

Replace `SQLiteProvider.kt` `run()` (lines 61-74) with:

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

- [ ] **Step 4: Fix `connect()` — try/finally + honor tryLock**

Replace `SQLiteProvider.kt` `connect()` (lines 76-89) with:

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

- [ ] **Step 5: Run the test to verify it PASSES**

Run (from `Server/`): `./mvnw test -Dtest=SQLiteProviderLockTests`
Expected: PASS (1 test).

- [ ] **Step 6: Full verify (tests + detekt)**

Run (from `Server/`): `./mvnw verify`
Expected: `BUILD SUCCESS`.

- [ ] **Step 7: Commit**

```bash
git add Server/src/main/core/integrations/sqlite/SQLiteProvider.kt \
        Server/src/test/kotlin/core/integrations/sqlite/SQLiteProviderLockTests.kt
git commit -m "fix(sqlite): release run() lock and connection in finally so a throwing query can't deadlock the GE"
```

---

### Task 2: Grand Exchange update worker survives a single bad offer

**Files:**
- Modify: `Server/src/main/core/game/ge/GrandExchange.kt:37-50` (the `boot()` worker loop only)

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces: no API change. The GE worker thread keeps matching offers, but a throw in one iteration is logged and skipped instead of killing the thread.

**Background (current state at `468031b2f`):** `boot()` starts a `Thread` named "GE Update Worker" running `while(true) { … }` with no `try/catch`. Any `RuntimeException` from `writeNew()`, `selectPotentialMatches()`, `exchange()`, or `tryExchangeWithBots()` terminates the thread permanently — offers then pile up in `pendingOffers` forever and no GE trade ever completes again until restart. `pendingOffers.takeFirst()` is a blocking call that can throw `InterruptedException` (shutdown signal). `SystemLogger.logGE(...)` is already used at line 35.

**Drift check:** `git diff --stat 468031b2f..HEAD -- Server/src/main/core/game/ge/GrandExchange.kt` → expect no output. If changed, re-read lines 32-53 and compare before proceeding.

- [ ] **Step 1: Establish the baseline — GE tests pass before the change**

Run (from `Server/`): `./mvnw test -Dtest=ExchangeTests`
Expected: all pass. (This suite is the regression gate; a unit test that kills a private worker thread mid-loop is not practical without mocking out-of-scope internals, so `ExchangeTests` guards that the guard is behavior-neutral for valid offers.)

- [ ] **Step 2: Confirm logging imports exist**

Open `Server/src/main/core/game/ge/GrandExchange.kt` and check the imports at the top for `core.api.log` and `core.tools.Log`. If either is missing, add:

```kotlin
import core.api.log
import core.tools.Log
```

(Reference: `SQLiteProvider.kt:3-4` imports them the same way.)

- [ ] **Step 3: Wrap the loop body in try/catch(Throwable), preserving interrupt semantics**

Replace the `Thread { … }.start()` block (lines 37-50) with:

```kotlin
        Thread {
            Thread.currentThread().name = "GE Update Worker"
            while (true) {
                try {
                    var offer = pendingOffers.takeFirst()
                    offer.writeNew()
                    offer = getOfferByUid(offer.uid) ?: continue
                    selectPotentialMatches(offer).asSequence()
                        .sortedBy { if (offer.sell) -it.offeredValue else it.offeredValue }
                        .filter { if (offer.sell) it.offeredValue >= offer.offeredValue else it.offeredValue <= offer.offeredValue }
                        .forEach { match -> exchange(offer, match) }
                    if (!offer.isBot && offer.amountLeft > 0 && !offer.sell)
                        tryExchangeWithBots(offer)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: Throwable) {
                    log(this::class.java, Log.ERR, "GE Update Worker caught an error processing an offer; continuing. ${e.message}")
                }
            }
        }.start()
```

- [ ] **Step 4: Run the GE tests to verify behavior is unchanged for valid offers**

Run (from `Server/`): `./mvnw test -Dtest=ExchangeTests`
Expected: all pass (same count as Step 1).

- [ ] **Step 5: Full verify (tests + detekt)**

Run (from `Server/`): `./mvnw verify`
Expected: `BUILD SUCCESS`.

- [ ] **Step 6: Commit**

```bash
git add Server/src/main/core/game/ge/GrandExchange.kt
git commit -m "fix(ge): guard update-worker loop so one bad offer can't kill the economy thread"
```

---

### Task 3: Upgrade the MySQL and SQLite JDBC drivers off known-vulnerable versions

**Files:**
- Modify: `Server/pom.xml:66-70` (MySQL), `Server/pom.xml:76-81` (SQLite)

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces: no source-visible change. Driver artifacts only; the JDBC driver class names are unchanged and the code references drivers only via `SQLiteDataSource` / JDBC URLs, never by artifact coordinates.

**Background (current state at `468031b2f`):** `mysql:mysql-connector-java:8.0.29` predates the CVE-2023-22102 fix (Connector/J 8.0.33); `org.xerial:sqlite-jdbc:3.36.0.3` is affected by CVE-2023-32697 (fixed 3.41.2.2). The `mysql:mysql-connector-java` coordinates were deprecated after 8.0.31; 8.0.33+ ships under `com.mysql:mysql-connector-j`.

**Drift check:** `git diff --stat 468031b2f..HEAD -- Server/pom.xml` → expect no output. If changed, re-read lines 66-81 and compare.

- [ ] **Step 1: Bump the MySQL connector to 8.0.33 (new coordinates)**

In `Server/pom.xml`, replace the block at lines 66-70:

```xml
    <dependency>
      <groupId>mysql</groupId>
      <artifactId>mysql-connector-java</artifactId>
      <version>8.0.29</version>
    </dependency>
```

with:

```xml
    <dependency>
      <groupId>com.mysql</groupId>
      <artifactId>mysql-connector-j</artifactId>
      <version>8.0.33</version>
    </dependency>
```

- [ ] **Step 2: Bump sqlite-jdbc to 3.45.3.0**

In `Server/pom.xml`, replace the block at lines 76-81:

```xml
    <dependency>
      <groupId>org.xerial</groupId>
      <artifactId>sqlite-jdbc</artifactId>
      <version>3.36.0.3</version>
      <scope>compile</scope>
    </dependency>
```

with:

```xml
    <dependency>
      <groupId>org.xerial</groupId>
      <artifactId>sqlite-jdbc</artifactId>
      <version>3.45.3.0</version>
      <scope>compile</scope>
    </dependency>
```

- [ ] **Step 3: Resolve the new dependencies**

Run (from `Server/`): `./mvnw -q dependency:resolve`
Expected: exit 0; the new artifacts download and resolve.

- [ ] **Step 4: Run the storage-sensitive suites**

Run (from `Server/`): `./mvnw test -Dtest=ProductionAuthenticatorTests,DevelopmentAuthenticatorTests,ExchangeTests`
Expected: all pass. (If a suite that passed before now fails, that is a real driver-behavior regression — STOP and report; do not edit source to paper over it.)

- [ ] **Step 5: Full verify (tests + detekt)**

Run (from `Server/`): `./mvnw verify`
Expected: `BUILD SUCCESS`.

- [ ] **Step 6: Commit**

```bash
git add Server/pom.xml
git commit -m "chore(deps): bump mysql-connector to 8.0.33 and sqlite-jdbc to 3.45.3.0 (CVE fixes)"
```

---

### Task 4: Characterization test for the full account save/load round-trip

**Files:**
- Test: `Server/src/test/kotlin/content/AccountSaveLoadTests.kt` (create)

**Interfaces:**
- Consumes: `TestUtils.getMockPlayer(name)` → `MockPlayer` (rights ADMINISTRATOR by default); `MockPlayer.relog(ticksToWait: Int = -1)` performs a real `PlayerSaver.populate()` → clear → `PlayerSaveParser.parseData()` round-trip; `player.inventory` / `player.bank` / `player.equipment` are `Container`s with `add(Item(id, amount))`, `getAmount(Item)`, `containsItem(Item)`; `player.skills.addExperience(skillId, xp)` / `getExperience(skillId)`; `player.questRepository.points`.
- Produces: a new test class only. No production API.

**Background (current state at `468031b2f`):** `PlayerSaver`/`PlayerSaveParser` serialize an entire account (inventory, bank, equipment, skills, quest points, varps). The only existing round-trip assertion is skills-only (`SkillsTests.saveDynamicLevelsTest`). `MockPlayer.relog()` already runs the full save→clear→parse cycle but nothing asserts against it. This task locks in current behavior — it is a **characterization** test: if any assertion fails on a correct-signature run, that is a real save/load data-loss bug to report (STOP), not something to weaken.

**Drift check:** `git diff --stat 468031b2f..HEAD -- Server/src/main/core/game/node/entity/player/info/login/PlayerSaver.kt Server/src/main/core/game/node/entity/player/info/login/PlayerSaveParser.kt Server/src/test/kotlin/TestUtils.kt` → expect no output. If changed, re-read `MockPlayer.relog()` (`TestUtils.kt:155`) before proceeding.

- [ ] **Step 1: Create the skeleton and confirm the harness boots**

Create `Server/src/test/kotlin/content/AccountSaveLoadTests.kt`:

```kotlin
package content

import TestUtils.getMockPlayer
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.rs09.consts.Items
import core.game.node.item.Item

class AccountSaveLoadTests {
    init {
        TestUtils.preTestSetup()
    }

    @Test
    fun emptyPlayerSurvivesRelog() {
        val player = getMockPlayer("saveload-empty")
        player.relog()
        Assertions.assertEquals(28, player.inventory.freeSlots())
    }
}
```

- [ ] **Step 2: Run it to confirm the harness/imports work (PASS)**

Run (from `Server/`): `./mvnw test -Dtest=AccountSaveLoadTests`
Expected: PASS (1 test). This validates the package, imports, and `relog()` harness before real assertions are added. (If the `Item` import path differs, grep `import core.game.node.item.Item` in `Server/src/test/kotlin` and use the path that resolves. If `freeSlots()` is named differently, open `Server/src/main/core/game/container/Container.java` and use the actual empty-inventory query.)

- [ ] **Step 3: Add the container round-trip test**

Add this method to `AccountSaveLoadTests`:

```kotlin
    @Test
    fun containersSurviveRelog() {
        val player = getMockPlayer("saveload-containers")
        player.inventory.clear(); player.bank.clear(); player.equipment.clear()

        player.inventory.add(Item(Items.COINS_995, 5000))
        player.inventory.add(Item(Items.ABYSSAL_WHIP_4151, 1))
        player.bank.add(Item(Items.COINS_995, 1_000_000))
        player.bank.add(Item(Items.SHARK_385, 100))
        player.equipment.add(Item(Items.RUNE_PLATEBODY_1127, 1))

        player.relog()

        Assertions.assertEquals(5000, player.inventory.getAmount(Item(Items.COINS_995)))
        Assertions.assertTrue(player.inventory.containsItem(Item(Items.ABYSSAL_WHIP_4151, 1)))
        Assertions.assertEquals(1_000_000, player.bank.getAmount(Item(Items.COINS_995)))
        Assertions.assertEquals(100, player.bank.getAmount(Item(Items.SHARK_385)))
        Assertions.assertTrue(player.equipment.containsItem(Item(Items.RUNE_PLATEBODY_1127, 1)))
    }
```

- [ ] **Step 4: Add the skills + quest-points round-trip test**

Add this method to `AccountSaveLoadTests`:

```kotlin
    @Test
    fun skillsAndQuestPointsSurviveRelog() {
        val player = getMockPlayer("saveload-progress")
        player.skills.addExperience(core.game.node.entity.skill.Skills.WOODCUTTING, 10_000.0)
        val xpBefore = player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING)
        val qpBefore = player.questRepository.points

        player.relog()

        Assertions.assertEquals(xpBefore, player.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING), 0.001)
        Assertions.assertEquals(qpBefore, player.questRepository.points)
    }
```

- [ ] **Step 5: Run the full test class (PASS)**

Run (from `Server/`): `./mvnw test -Dtest=AccountSaveLoadTests`
Expected: PASS (3 tests). **If `containersSurviveRelog` or `skillsAndQuestPointsSurviveRelog` fails**, that is a real save/load data-loss bug — STOP and report exactly which container/item/field was lost. Do NOT weaken the assertion and do NOT edit `PlayerSaver`/`PlayerSaveParser`. (If a method name like `getAmount`/`containsItem`/`getExperience` doesn't resolve, open `Container.java` / `Skills.java` and substitute the actual public query method — that is a signature fix, not an assertion weakening.)

- [ ] **Step 6: Full verify (tests + detekt)**

Run (from `Server/`): `./mvnw verify`
Expected: `BUILD SUCCESS`.

- [ ] **Step 7: Commit**

```bash
git add Server/src/test/kotlin/content/AccountSaveLoadTests.kt
git commit -m "test(save): characterization test for full account save/load round-trip"
```

---

### Task 5: Warn loudly on auth-disabled startup and align the insecure source default

**Files:**
- Modify: `Server/src/main/core/ServerConstants.kt:18`
- Modify: `Server/src/main/core/auth/Auth.kt`

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces: no API change. `Auth.configure()` keeps its signature; it now logs a warning banner when `USE_AUTH` is false.

**Background (current state at `468031b2f`):** With `use_auth = false` the server uses `DevelopmentAuthenticator`, which auto-creates any username with no password check (intended for LAN/dev). There is no startup signal warning an operator who runs this on a public interface. Separately, the source default `NOAUTH_DEFAULT_ADMIN = true` (`ServerConstants.kt:18`) contradicts the config parser, which defaults the same key to `false` (`ServerConfigParser.kt:146`) — so the code default is only reachable when the parser never runs. `Auth.configure()` is called once from `GameWorld.kt:168`. **This task must NOT block startup or binding** — LAN/dev use with `use_auth = false` must keep working; the shipped `default.conf` sets both keys intentionally and is not touched.

**Drift check:** `git diff --stat 468031b2f..HEAD -- Server/src/main/core/auth/Auth.kt Server/src/main/core/ServerConstants.kt` → expect no output. If changed, re-read `ServerConstants.kt:18` and `Auth.kt` before proceeding.

- [ ] **Step 1: Baseline — auth suites pass before the change**

Run (from `Server/`): `./mvnw test -Dtest=DevelopmentAuthenticatorTests,ProductionAuthenticatorTests`
Expected: all pass. (These guard authenticator selection and account creation. If any test asserts that a no-auth account SHOULD be admin, STOP and report — the insecure default would be load-bearing.)

- [ ] **Step 2: Align the insecure source default**

In `Server/src/main/core/ServerConstants.kt:18`, change:

```kotlin
        var NOAUTH_DEFAULT_ADMIN: Boolean = true
```

to:

```kotlin
        var NOAUTH_DEFAULT_ADMIN: Boolean = false
```

- [ ] **Step 3: Add the startup warning to the no-auth branch**

In `Server/src/main/core/auth/Auth.kt`, add these imports at the top (below the existing `import core.ServerConstants`):

```kotlin
import core.api.log
import core.tools.Log
```

Then replace the authenticator assignment in `configure()`:

```kotlin
        authenticator = if (ServerConstants.USE_AUTH)
            ProductionAuthenticator().also { it.configureFor(storageProvider) }
        else
            DevelopmentAuthenticator().also { it.configureFor(storageProvider) }
```

with:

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

- [ ] **Step 4: Run the auth suites (PASS)**

Run (from `Server/`): `./mvnw test -Dtest=DevelopmentAuthenticatorTests,ProductionAuthenticatorTests`
Expected: all pass (no-auth login still works; only a warning was added).

- [ ] **Step 5: Full verify (tests + detekt)**

Run (from `Server/`): `./mvnw verify`
Expected: `BUILD SUCCESS`.

- [ ] **Step 6: Commit**

```bash
git add Server/src/main/core/ServerConstants.kt Server/src/main/core/auth/Auth.kt
git commit -m "fix(auth): warn on auth-disabled startup and default NOAUTH_DEFAULT_ADMIN to false"
```

---

### Task 6: Update the plan index

**Files:**
- Modify: `plans/README.md` (status table)

- [ ] **Step 1: Mark all five as DONE**

In `plans/README.md`, update the "Execution order & status" table so plans 001–005 read `DONE` in the Status column.

- [ ] **Step 2: Commit**

```bash
git add plans/README.md
git commit -m "docs(plans): mark improve-batch findings 001-005 as done"
```

---

## Self-Review

**Spec coverage:** The "spec" is the five vetted findings in `plans/001-*.md`…`005-*.md`. Task 1 ↔ plan 001 (SQLite lock leak), Task 2 ↔ 002 (GE worker guard), Task 3 ↔ 003 (JDBC bumps), Task 4 ↔ 004 (save/load test), Task 5 ↔ 005 (auth warning). Task 6 closes out the index. No finding is dropped; the eight deferred + rejected findings in `plans/README.md` are intentionally out of scope for this batch.

**Placeholder scan:** No "TBD"/"handle edge cases"/"similar to Task N" — every code step inlines the exact code, every run step gives the exact command and expected result. The only conditional substitutions (Item import path, container query method names) are explicit signature-resolution instructions with the file to check, not hidden work.

**Type consistency:** `SQLiteProvider.run(closure)` / `connect()` signatures preserved across Task 1. `MockPlayer.relog()`, `Container.add/getAmount/containsItem`, `Skills.addExperience/getExperience`, `questRepository.points` are used consistently in Task 4 and match the verified live signatures. `NOAUTH_DEFAULT_ADMIN` / `USE_AUTH` / `log(_, Log.WARN, _)` consistent in Task 5. Commit-message scopes match the conventional-commit style in `git log`.
