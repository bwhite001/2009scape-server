# Plan 004: Characterization test for the full account save/load round-trip

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `plans/README.md`.
>
> **Drift check (run first)**: from the repo root,
> `git diff --stat 468031b2f..HEAD -- Server/src/main/core/game/node/entity/player/info/login/PlayerSaver.kt Server/src/main/core/game/node/entity/player/info/login/PlayerSaveParser.kt Server/src/test/kotlin/TestUtils.kt`
> If any changed, re-read them before proceeding; on a behavior mismatch with
> this plan's assumptions, treat it as a STOP condition.

## Status

- **Priority**: P2
- **Effort**: M
- **Risk**: LOW (pure test addition)
- **Depends on**: none
- **Category**: tests
- **Planned at**: commit `468031b2f`, 2026-07-11

## Why this matters

`PlayerSaver.populate()` → `PlayerSaveParser.parseData()` is the code that
serializes and deserializes an entire player account: inventory, bank,
equipment, skills, quest points, and varps. A regression anywhere in this path
silently corrupts or wipes **real player accounts** on their next login. Today
the only round-trip assertion in the test suite is for skills
(`SkillsTests.saveDynamicLevelsTest`). The full-account round-trip harness
already exists — `MockPlayer.relog()` runs a real save → clear → parse cycle —
but nothing asserts against it; it is used only as setup plumbing. This plan adds
a characterization test that locks in current save/load behavior for the highest
data-integrity path in the codebase, so future edits can't silently break it.

This is a **characterization** test: it captures what the code does *today*.
If any assertion fails while you write it, that is a finding to report (STOP),
not something to "fix" by loosening the assertion.

## Current state

- `Server/src/test/kotlin/TestUtils.kt` — test harness. `getMockPlayer(name)`
  (line 48) returns a `MockPlayer` (rights ADMINISTRATOR by default).
  `MockPlayer.relog(ticksToWait)` (line 155) performs the real round-trip:

  ```kotlin
  fun relog(ticksToWait: Int = -1) {
      val json = PlayerSaver(this).populate()   // serialize
      val parse = PlayerSaveParser(this)
      parse.saveFile = json
      close()
      timers.clearTimers(); inventory.clear(); bank.clear(); equipment.clear()
      skills = Skills(this); savedData = SavedData(this)
      questRepository = QuestRepository(this); varpManager = VarpManager(this)
      varpMap.clear(); saveVarp.clear(); scripts = ScriptProcessor(this)
      clearAttributes(); hasInit = false
      if (ticksToWait > 0) TestUtils.advanceTicks(ticksToWait, false)
      configureBasicProperties(); parse.parseData(); init()   // deserialize
  }
  ```

  So: mutate the player's state, call `relog()`, then assert the state survived.

- Container API (verified in existing tests): `player.inventory.add(Item(id, amount))`,
  `player.bank.add(Item(id, amount))`, `player.equipment.add(Item(id, amount))`.
  `Container.add(Item...)` returns `boolean`. Query with
  `container.getAmount(Item(id, ...))` or `container.contains(id, amount)`.
  Example from `Server/src/test/kotlin/ExchangeTests.kt:142`:
  `p.inventory.add(Item(Items.ABYSSAL_WHIP_4151, 10))`.

- Test bootstrap convention: every suite has `init { TestUtils.preTestSetup() }`.
  See `Server/src/test/kotlin/core/game/node/entity/skill/SkillsTests.kt:12-15`
  and `Server/src/test/kotlin/APITests.kt` — use those two as the structural
  pattern.

- Item ids: use the generated `Items` constants (import `org.rs09.consts.Items`),
  as `ExchangeTests`/`ShopTests` do. Pick stackable (e.g. coins) and
  non-stackable (e.g. a whip) items to cover both paths.

## Commands you will need

| Purpose   | Command (run from `Server/`)                       | Expected on success |
|-----------|----------------------------------------------------|---------------------|
| This test | `./mvnw test -Dtest=AccountSaveLoadTests`          | build success, tests pass |
| Full verify | `./mvnw verify`                                  | BUILD SUCCESS (tests + detekt) |

(`./mvnw` is the bundled Maven wrapper in `Server/`. Do NOT use a system `mvn`.)

## Scope

**In scope** (the only file you should create):
- `Server/src/test/kotlin/content/AccountSaveLoadTests.kt` (create)

**Out of scope** (do NOT touch):
- `PlayerSaver.kt`, `PlayerSaveParser.kt`, `TestUtils.kt`, and any production
  code. This plan adds a test only. If the round-trip loses data, STOP and
  report — do not modify the save/load code here (that becomes its own bugfix
  plan).

## Git workflow

- Branch: `advisor/004-account-save-load-test`
- Commit style: conventional commits (e.g.
  `test(save): characterization test for full account save/load round-trip`).
- Do NOT push or open a merge request unless the operator instructs it.

## Steps

### Step 1: Create the test skeleton and confirm the harness boots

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
        Assertions.assertEquals(0, player.inventory.freeSlots().let { 28 - it })
    }
}
```

**Verify**: `./mvnw test -Dtest=AccountSaveLoadTests` (from `Server/`) → the one
test passes. This confirms the package, imports, and harness work before you add
the real assertions. (If `Item` import path differs, resolve it — search
`import core.game.node.item.Item` usage in `Server/src/test/kotlin`.)

### Step 2: Add the container round-trip assertions

Add a test that populates inventory, bank, and equipment, relogs, and asserts
each item survived. Use `getAmount` / `contains` — do NOT assert on slot indices
(the bank re-sorts). Example:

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

If `containsItem` / `getAmount` are named differently on `Container`, use the
method actually present (open
`Server/src/main/core/game/container/Container.java` and pick the public query
method — `getAmount(Item)` and `containsItem(Item)` / `contains(int, int)` exist).

**Verify**: `./mvnw test -Dtest=AccountSaveLoadTests` (from `Server/`) → both
tests pass. **If `containersSurviveRelog` fails**, that means the save/load path
is losing container data — STOP and report which container/item was lost (this
is a real bug, finding it is a win, but the fix is a separate plan).

### Step 3: Add skills + quest-points round-trip assertions

Extend with a test that grants XP and sets quest points, relogs, and asserts:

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

Adjust `addExperience` / `getExperience` / `questRepository.points` to the exact
signatures if the compiler objects — confirm against
`Server/src/main/core/game/node/entity/skill/Skills.java` and
`SkillsTests.kt` (which already references `player.skills`).

**Verify**: `./mvnw test -Dtest=AccountSaveLoadTests` (from `Server/`) → all
three tests pass.

### Step 4: Full verify (detekt included)

**Verify**: `./mvnw verify` (from `Server/`) → BUILD SUCCESS.

## Test plan

- New file `AccountSaveLoadTests.kt` with three tests: empty-player relog,
  container round-trip (inventory + bank + equipment, stackable + non-stackable),
  skills XP + quest-points round-trip.
- Structural pattern: `SkillsTests.kt` (round-trip + `init { preTestSetup() }`)
  and `ExchangeTests.kt` (container `.add(Item(...))` usage).
- Verification: `./mvnw test -Dtest=AccountSaveLoadTests` → 3 tests pass;
  `./mvnw verify` → BUILD SUCCESS.

## Done criteria

ALL must hold:

- [ ] `Server/src/test/kotlin/content/AccountSaveLoadTests.kt` exists with the
      three tests above (or their adjusted-signature equivalents).
- [ ] `./mvnw test -Dtest=AccountSaveLoadTests` passes (3 tests).
- [ ] `./mvnw verify` (from `Server/`) exits 0.
- [ ] No production code modified — only the new test file (`git status`).
- [ ] `plans/README.md` status row for 004 updated.

## STOP conditions

Stop and report (do not improvise) if:

- Any round-trip assertion fails on the FIRST correct-signature run — that is a
  real save/load data-loss bug; report exactly which field/item was lost. Do NOT
  weaken the assertion to make it pass, and do NOT edit `PlayerSaver`/`PlayerSaveParser`.
- `MockPlayer.relog()` is not accessible or its behavior differs from the
  "Current state" excerpt (drift).
- Container query method names differ and you cannot find the public equivalents
  after reading `Container.java`.

## Maintenance notes

- These are characterization tests: they assert current behavior. If a future
  intentional save-format change breaks them, update the assertions deliberately
  and bump `CURRENT_SAVEFILE_VERSION` handling as the code requires.
- This test only covers the in-memory round-trip via `relog()`. The MySQL-backed
  `SQLStorageProvider` is still untested (separate finding TEST-02) — a follow-up
  could parameterize account persistence over an embedded DB (direction DIR-02).
- Reviewer should scrutinize that assertions use value/amount checks, not slot
  indices, so bank re-sorting doesn't cause false failures.
