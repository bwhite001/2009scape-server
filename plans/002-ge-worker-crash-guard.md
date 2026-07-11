# Plan 002: Grand Exchange update worker survives a single bad offer instead of dying silently

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `plans/README.md`.
>
> **Drift check (run first)**: from the repo root,
> `git diff --stat 468031b2f..HEAD -- Server/src/main/core/game/ge/GrandExchange.kt`
> If that file changed since this plan was written, compare the "Current state"
> excerpt below against the live code before proceeding; on a mismatch, treat
> it as a STOP condition.

## Status

- **Priority**: P1
- **Effort**: S
- **Risk**: LOW
- **Depends on**: none (complements 001)
- **Category**: bug
- **Planned at**: commit `468031b2f`, 2026-07-11

## Why this matters

The Grand Exchange runs offer matching on a single dedicated thread started in
`GrandExchange.boot()`. Its body is an unguarded `while (true) { ... }`: it takes
an offer off a blocking queue, writes it, finds matches, and calls `exchange()`.
None of that is wrapped in a `try/catch`. Any `RuntimeException` from those calls
(a SQL error surfacing through `GEDB.run`, an NPE in `exchange`, a malformed DB
row) terminates the thread permanently. Once dead, offers accumulate in
`pendingOffers` forever and **no GE offer is ever matched or fulfilled again** —
players' coins and items sit locked in limbo with no visible error, until the
server restarts. This is the economy's most critical background loop and it has
no resilience.

## Current state

- `Server/src/main/core/game/ge/GrandExchange.kt` — GE controller. The worker
  thread is created in `boot()` (lines 32–53).

Excerpt as it exists today (`GrandExchange.kt:37-50`):

```kotlin
        Thread {
            Thread.currentThread().name = "GE Update Worker"
            while(true) {
                var offer = pendingOffers.takeFirst()
                offer.writeNew()
                offer = getOfferByUid(offer.uid) ?: continue
                selectPotentialMatches(offer).asSequence()
                    .sortedBy { if (offer.sell) -it.offeredValue else it.offeredValue }
                    .filter { if (offer.sell) it.offeredValue >= offer.offeredValue else it.offeredValue <= offer.offeredValue }
                    .forEach { match -> exchange(offer, match) }
                if (!offer.isBot && offer.amountLeft > 0 && !offer.sell)
                    tryExchangeWithBots(offer)
            }
        }.start()
```

Logging convention in this file: `SystemLogger.logGE("...")` is already used at
line 35 (`SystemLogger.logGE("Initializing GE Update Worker")`). For error
logging, use the project's `core.api.log` helper:
`log(this::class.java, Log.ERR, "...")`. Check the existing imports at the top of
`GrandExchange.kt`; if `core.api.log` / `core.tools.Log` are not imported, add
them (other core files import them the same way — see `SQLiteProvider.kt:3-4`).

Note: `pendingOffers.takeFirst()` is a blocking call (a `LinkedBlockingDeque`);
it can throw `InterruptedException`. The catch must not swallow interruption in a
way that busy-loops — see Step 1.

## Commands you will need

| Purpose   | Command (run from `Server/`)                  | Expected on success |
|-----------|-----------------------------------------------|---------------------|
| GE tests  | `./mvnw test -Dtest=ExchangeTests`            | build success, tests pass |
| Full verify | `./mvnw verify`                             | BUILD SUCCESS (tests + detekt) |

(`./mvnw` is the bundled Maven wrapper in `Server/`. Do NOT use a system `mvn`.)

## Scope

**In scope** (the only file you should modify):
- `Server/src/main/core/game/ge/GrandExchange.kt` — only the `boot()` worker loop.

**Out of scope** (do NOT touch):
- `exchange()`, `selectPotentialMatches()`, `tryExchangeWithBots()`,
  `getOfferByUid()` — do not change their logic. The fix is a guard around the
  loop body, not a change to matching.
- `GrandExchangeOffer.kt`, `GEDB.kt`, and any SQL — out of scope here.

## Git workflow

- Branch: `advisor/002-ge-worker-crash-guard`
- Commit style: conventional commits (e.g.
  `fix(ge): guard update-worker loop so one bad offer can't kill the economy thread`).
- Do NOT push or open a merge request unless the operator instructs it.

## Steps

### Step 1: Wrap the per-iteration loop body in try/catch(Throwable)

Keep `while (true)`, but move the per-offer work into a `try` that catches
`Throwable`, logs it with context, and `continue`s. Preserve interrupt
semantics: if the caught throwable is an `InterruptedException`, restore the
interrupt flag and break the loop (the thread was asked to stop).

Target shape:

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

Important: `continue` inside a `try` in Kotlin jumps to the loop condition
normally — the `getOfferByUid(...) ?: continue` still works. Verify the `log`
and `Log` imports exist (add if missing).

**Verify**: `./mvnw verify` (from `Server/`) → BUILD SUCCESS.

### Step 2: Confirm existing GE tests still pass

The GE has the best existing coverage in the repo. Ensure the guard didn't
change observable behavior for well-formed offers.

**Verify**: `./mvnw test -Dtest=ExchangeTests` (from `Server/`) → all pass.

## Test plan

- No new unit test is required or practical here: the worker is a private
  `Thread` started inside `boot()`, and simulating a mid-loop throw would mean
  mocking `exchange()`/DB internals that are out of scope. The guard is a
  well-understood resilience wrapper; the risk is behavior change on the happy
  path, which `ExchangeTests` already covers.
- If you want defence-in-depth, you MAY add an assertion to `ExchangeTests`
  that after submitting a batch of valid offers the worker thread is still
  alive — but only if it fits the existing test style without new infrastructure.
  Do not stand up new threading harnesses for this.
- Verification: `./mvnw test -Dtest=ExchangeTests` → all pass (same count as before, plus any you added).

## Done criteria

ALL must hold:

- [ ] `./mvnw verify` (from `Server/`) exits 0.
- [ ] `./mvnw test -Dtest=ExchangeTests` passes.
- [ ] The `while (true)` loop body in `boot()` is inside a `try` that catches
      `Throwable` and `continue`s, with `InterruptedException` handled separately
      (`grep -n "catch" GrandExchange.kt` shows the new catches in `boot`).
- [ ] Only `GrandExchange.kt` is modified (`git status`).
- [ ] `plans/README.md` status row for 002 updated.

## STOP conditions

Stop and report (do not improvise) if:

- The `boot()` loop doesn't match the "Current state" excerpt (drift).
- `core.api.log` / `core.tools.Log` cannot be imported/resolved from this file
  (report the actual logging facility available in `GrandExchange.kt`).
- `ExchangeTests` fails after the change (the guard should be behavior-neutral
  for valid offers — a failure means something else is wrong; report it).

## Maintenance notes

- This guard makes failures visible in logs instead of silent thread death;
  after it lands, watch server logs for "GE Update Worker caught an error" —
  each occurrence is a real bug in `exchange()`/matching that was previously
  invisible and should be filed separately.
- Pairs with plan 001: the most common source of a throw here is a SQL error
  bubbling up through `GEDB.run`, which 001 makes non-fatal to the lock.
- Reviewer should confirm the `continue`/`break` control flow is correct inside
  the `try` and that interruption still stops the thread cleanly on shutdown.
