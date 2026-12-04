# Database facade + ghosts primary key design

Date: 2026-12-04
Status: Draft for review

## Intent

Make the database layer simpler to use and impossible to misuse. Two pains drove this, both confirmed by the user: hand-written row mapping and per-call-site threading decisions, and a real data bug found during review. Kotlin code should say what it stores; one small facade should decide where every query runs.

## Why

- **Data bug (must fix):** `ghosts` has no primary key and no unique index. Exposed's `upsert` resolves conflict keys from PK, then unique indices; finding neither it emits `INSERT ... ON CONFLICT DO UPDATE` with an empty conflict target. Verified against SQLite: the conflict never fires and the statement inserts a duplicate row. So every player death adds another `ghosts` row instead of replacing the previous one. Reads still pick an arbitrary row, so nothing visibly breaks, but the one-row-per-player contract is broken and the table bloats.
- Threading is decided at every call site: callers must remember `DbExecutor.submit`, and two writes still run on the main thread (`PendingDeathInvRepository.insert` in `OnDeathListener`, plus startup/shutdown paths).
- Both repositories hand-map every column, and `GhostCache` updates are tangled inside `GhostRepository`.

## Goals

- One place owns connection, threading, and the main-thread rule.
- Repository methods declare their own threading; call sites never touch an executor.
- `ghosts` gets a primary key with a deduplicating migration for existing databases.
- `GhostCache` updates move to the services that own ghost lifecycle.
- Main-thread blocking calls become visible (warning) instead of silent.

## Non-goals

- No new database engines, no coroutines, no DAO/Entity API, no repository interfaces.
- No removal of the dead `expires_at` columns and no `respawn_word` rename (each needs its own migration; low value, real risk).
- No query performance work: SQLite with WAL at this row count is not a bottleneck.
- No test harness (unchanged from prior decisions); verification is build plus a live Paper boot.

## Constraints

- Exposed 1.3.0 (`v1` namespace), SQLite via xerial driver, Kotlin 2.4.0, Paper 1.21.1.
- SQLite cannot `ALTER TABLE ADD PRIMARY KEY`; the migration must rebuild the table.
- Configurate's transitive `kotlinx-coroutines` is on the classpath but stays unused.

## Approaches considered

1. **Thin `Db` facade (chosen).** One object owns connect/migrate/query/async; repositories keep their names and gain self-threading methods. Pros: ~100 lines, no new dependencies, removes both pains, smallest call-site diff. Cons: a small custom layer.
2. **Exposed DAO/Entity.** Least mapping code, but entities are transaction-scoped and lazy, which fights the explicit `GhostState`/`CorpseState` model and the single-thread executor. Bigger rewrite of every call site.
3. **Interface-based repository classes.** Cleanest structure for future testing but adds ceremony, keeps threading at call sites, and fixes neither pain.

## Design

### `Db` object (replaces `DatabaseManager` + `DbExecutor`)

New file `storage/database/Db.kt`:

```kotlin
object Db {
    fun connect(plugin: JavaPlugin)      // opens SQLite with WAL + busy_timeout=5000,
                                         // runs the ghosts migration, then SchemaUtils.create
    fun <T> query(block: Transaction.() -> T): T        // blocking; WARNs if called on the main thread
    fun <T> queryOnMain(block: Transaction.() -> T): T  // blocking escape hatch for startup/shutdown; no warning
    fun async(block: () -> Unit)         // fire-and-forget on the single DB thread; logs failures
    fun shutdown(); fun awaitTermination(timeout: Long, unit: TimeUnit)
}
```

- `query` warns (does not throw) when `Bukkit.isPrimaryThread()`; the message names the rule, e.g. `"blocking DB call on the main thread"`. Warning instead of throwing keeps production servers alive.
- `async` keeps today's `DbExecutor` behavior: single daemon thread named `deathpro-db`, FIFO, exceptions logged with the task.
- `connect` absorbs `DatabaseManager.connect` (driver, WAL URL, `SchemaUtils.create`, `addMissingColumnsStatements`) plus the migration below. `database` stays exposed for the migration only.

### `ghosts` primary key + migration

`GhostTable` gains `override val primaryKey = PrimaryKey(playerUuid)` and loses the now-redundant `playerUuid.index()` (the PK implies a unique index; the old non-unique index dies with the rebuilt table).

Migration in `Db.connect`, before `SchemaUtils.create`, idempotent:

1. Read the stored DDL: `SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'ghosts'`. If the table is absent, or the DDL already contains `PRIMARY KEY`, skip.
2. Otherwise, inside the existing transaction:
   - `DROP TABLE IF EXISTS ghosts_new`
   - Create `ghosts_new` via a private Exposed table object with the same columns plus the PK (Exposed handles types/naming; it is dropped and renamed in the same boot so it never persists).
   - Copy with dedup, keeping each player's most recent row: `INSERT OR IGNORE INTO ghosts_new (<columns>) SELECT <columns> FROM ghosts ORDER BY rowid DESC` (highest rowid = most recent insert).
   - `DROP TABLE ghosts`, then `ALTER TABLE ghosts_new RENAME TO ghosts`.
3. Then `SchemaUtils.create(...)` runs as today (no-op for `ghosts`), followed by `addMissingColumnsStatements`.

Crash mid-migration is safe: the next boot either sees the old table (redoes the rebuild) or the new table (skips).

### Repositories keep their names, own their threading

Repositories stay objects. Each method picks threading once; call sites lose all `DbExecutor` knowledge. Reads take `UUID` instead of `Player`.

```kotlin
object GhostRepository {
    fun get(uuid: UUID): GhostState? = Db.query { ... }            // blocking read
    fun insert(state: GhostState) = Db.async { ... }               // fire-and-forget write
    fun delete(uuid: UUID) = Db.async { ... }
    fun updateRemaining(uuid: UUID, seconds: Long) = Db.async { ... }
    fun flush(snapshot: Map<UUID, Long>) = Db.async { ... }
}
```

The general rule: single-shot operations are self-threading exactly as above; **compound read-then-hop sequences keep one `Db.async { }` wrapper at the call site** and call blocking repository methods inside it. Only single-operation wrappers disappear.

- `GhostRepository`: `insert` becomes a plain blocking `upsert` inside `Db.async` (the PK makes it a true upsert). No `GhostCache` calls remain in the file. `GhostState.playerName` is dropped: it is only ever written, never read, and the table stores no name column, so a UUID-based read could not fill it honestly.
- `CorpseRepository`: same pattern. `loadActive()` is a blocking `Db.query` read; `insert`, `delete`, `updateRemaining(s)` become `Db.async`. `CorpseService.restoreCorpse` KEEPS its `Db.async { }` wrapper (load + main-thread hop is a compound sequence); only the inner `DbExecutor.submit` spelling changes.
- `PendingDeathInvRepository`: `insert` is split — the caller serializes the inventory on the main thread (CPU-only NBT work, as today) and stores the bytes via `Db.async`. This removes the last hot-path main-thread write. Accepted tradeoff: a server crash in the milliseconds between death and the async write loses that pending inventory; bounded by the 10s ghost countdown and far rarer than today's main-thread write cost. The other two methods are blocking primitives used inside `GhostService.finishGhostMode`'s existing single `Db.async { }` wrapper — `load(uuid): ByteArray?` (blocking read) then `remove(uuid)` (blocking delete) in the same task, so the read-then-delete ordering is guaranteed and no warning fires (the DB thread is not the main thread).
- `flushRemaining` in `GhostRepository` is called synchronously from `onDisable` and must complete before shutdown: it becomes `Db.queryOnMain`-based (`flushNow`), while the periodic autosave path uses the `Db.async` variant. One method, two explicit entry points, per call site today.

Row mapping stays as private `ResultRow.toX()` extensions inside each repository file (existing pattern; the facade removes the surrounding boilerplate, not the mapping itself).

### Call-site changes

- `DeathproRemake`: `DatabaseManager(this).connect()` becomes `Db.connect(this)`; `loadAllGhostsIntoCache` runs inside `Db.queryOnMain` (startup, blocking, no warning); `onDisable` keeps `Db.shutdown()` + `awaitTermination`; imports drop `DbExecutor`.
- `GhostService`: `GhostCache.add(state.playerUuid)` after `GhostRepository.insert(state)`; `GhostCache.remove(uuid)` in `finishGhostMode` after `delete`; `restoreGhostMode` and `exitGhostMode` keep their single `Db.async { }` wrappers (compound read-then-hop sequences) and call the blocking repository methods inside them.
- `CorpseService`: `DbExecutor.submit { CorpseRepository.insert(corpse) }` becomes `CorpseRepository.insert(corpse)`; `restoreCorpse`'s load and the per-corpse deletes drop their explicit wrappers.
- `OnQuitListener`: `DbExecutor.submit { ... }` wrappers dropped; `saveCorpseData` unchanged except repository calls; the `plugin.isEnabled == false` path may emit one shutdown-time main-thread warning from `loadActive` — accepted (single line, honest).
- `OnDeathListener`: serializes the inventory as today, then `PendingDeathInvRepository.insert(uuid, bytes)` stores asynchronously.
- `OnJoinListener`: drops its unused `GhostRepository` import.
- `model/GhostState.kt`: loses the write-only `playerName` field.

### Files

- Create: `storage/database/Db.kt`, `storage/database/GhostsPkMigration.kt` (Bukkit-free so it can run standalone)
- Delete: `storage/database/DatabaseManager.kt`, `storage/database/DbExecutor.kt`
- Modify: `storage/database/table/GhostTable.kt`
- Modify: `repository/GhostRepository.kt`, `repository/CorpseRepository.kt`, `repository/PendingDeathInvRepository.kt`
- Modify: `service/GhostService.kt`, `service/CorpseService.kt`, `eventlistener/OnQuitListener.kt`, `eventlistener/OnDeathListener.kt`, `eventlistener/OnJoinListener.kt`, `DeathproRemake.kt`

## Verification

**Standing rule: never run the local Paper server (`runServer` or any server boot). This machine cannot handle it.** All verification is build-level or standalone-JVM.

1. `./gradlew build --no-daemon` passes.
2. Migration correctness, standalone JVM (no Paper): using the Gradle-cache Exposed/SQLite jars plus the compiled classes, run the migration against a fixture database built with the OLD `ghosts` schema (no PK, two duplicate rows for one uuid with different `remaining_seconds`). Assert: the rebuilt DDL contains `PRIMARY KEY`, one row per uuid survives, and the surviving row is the one with the higher rowid. This requires the migration to live in its own Bukkit-free file (`storage/database/GhostsPkMigration.kt`) so it can run outside the plugin.
3. Upsert correctness, same standalone setup: against a fresh database with the real `GhostTable` (post-PK), run the upsert twice for one uuid and assert exactly one row remains with the second write's values.
4. Grep gates: no `DbExecutor` or `DatabaseManager` references remain; `transaction {` appears only inside `storage/database/` and `repository/` (services and listeners never open transactions).
5. Jar checks: relocated Exposed/SQLite entries present, no top-level `org/jetbrains/exposed`, and no `DbExecutor.class` in the jar.
6. Runtime behaviors that need a live server (ghost write/restore/expire cycle, warning appearance) are explicitly deferred to the user's normal server testing; the code paths for them are covered by the design's failure-isolation rules and the standalone tests above.

## Left to the builder

- Exact warning message wording for the main-thread guard.
- Whether `flushRemaining`'s two entry points are two methods or one with a flag (both acceptable; keep call sites honest).
