# Database Facade + ghosts PK Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace `DatabaseManager`/`DbExecutor` with one `Db` facade that owns threading, fix the `ghosts` missing-primary-key data bug with a deduplicating migration, and make repository methods self-threading so call sites never touch an executor.

**Architecture:** `Db` absorbs connection/migration/query/async; `GhostsPkMigration` (Bukkit-free) rebuilds `ghosts` with a PK when needed; repositories keep their object names but each method declares blocking-read or async-write; services own `GhostCache`. Call sites lose all `DbExecutor` knowledge.

**Tech Stack:** Kotlin 2.4.0, Exposed 1.3.0 (`v1`), SQLite xerial, Paper 1.21.1, no new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-04-database-facade-design.md` (approved). The plan argues from the spec; executors read both.

## Global Constraints

- **Never run the local Paper server** (`runServer` or any boot). Verification is `./gradlew build --no-daemon`, standalone JVM checks, and jar inspection (repo `AGENTS.md`).
- WAL JDBC URL exact: `jdbc:sqlite:<file>?journal_mode=WAL&busy_timeout=5000`.
- `GhostsPkMigration` must not import Bukkit (standalone-runnable). `ghosts_new` column names match `GhostTable` verbatim, including `respawn_word`. Dedup keeps the highest rowid via `INSERT OR IGNORE ... ORDER BY rowid DESC`.
- `transaction {` is allowed only in `storage/database/**` and `repository/**`.
- No new dependencies; `kotlinx-coroutines` stays unused; keep `version=1.2.6`; commit style `feat:`/`fix:`/`build:`.
- Work happens on a new branch `feat/db-facade` cut from `main` (branch protection forbids direct main pushes).

## Review Focus

Inputs no automated test covers; each is pinned by a step in the owning task.

1. Existing database with duplicate ghost rows migrates keeping each player's most recent row -> Task 1 standalone check (fixture has two rows, asserts 9 survives).
2. Migration re-run on an already-migrated or fresh database must be a no-op -> Task 1 check (second `migrateIfNeeded` call, and the absent-table path).
3. The upsert must actually target the PK (the original bug) -> Task 1 check (two upserts, one row, second value wins), re-run in Task 4 against the final build.
4. Pending inventory must not be lost by a read/delete ordering split -> Task 3 grep step: `finishGhostMode` contains exactly ONE `Db.async` wrapping `load` then `remove`.
5. No blocking DB calls on the main thread in hot paths -> Task 3 grep step: zero `DbExecutor` references; `Db.async` wrappers only in the spec-allowed places (`GhostService` x3: restore, exit, finish-inventory; `CorpseService.restoreCorpse` x1).

---

### Task 1: ghosts primary key + migration + standalone check

**Files:**
- Create: `src/main/kotlin/org/firestorm/deathproRemake/storage/database/GhostsPkMigration.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/storage/database/table/GhostTable.kt`
- Create (throwaway, deleted before commit): `src/main/kotlin/org/firestorm/deathproRemake/storage/database/DbCheck.kt`
- Commit also: `AGENTS.md`, `docs/superpowers/specs/2026-12-04-database-facade-design.md`

**Interfaces:**
- Consumes: nothing new.
- Produces, consumed by Task 2: `GhostTable` with `PrimaryKey(playerUuid)`; `GhostsPkMigration.migrateIfNeeded(db: Database)`.

- [ ] **Step 1: Write the standalone check (RED)**

Create `DbCheck.kt` exactly:

```kotlin
package org.firestorm.deathproRemake.storage.database

import org.firestorm.deathproRemake.storage.database.table.GhostTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import java.io.File
import java.util.UUID

fun main() {
    val dir = File("/tmp/opencode/db-check").apply { mkdirs() }
    val dbFile = File(dir, "check.db").apply { delete() }
    val db = Database.connect(
        "jdbc:sqlite:${dbFile.absolutePath}?journal_mode=WAL&busy_timeout=5000",
        "org.sqlite.JDBC",
    )

    fun ddl(): String = transaction(db) {
        exec("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'ghosts'") { rs ->
            if (rs.next()) rs.getString(1) else null
        } ?: error("ghosts table missing")
    }
    fun countRows(uuid: UUID): Int = transaction(db) {
        exec("SELECT COUNT(*) FROM ghosts WHERE player_uuid = '$uuid'") { rs -> rs.next(); rs.getInt(1) }!!
    }
    fun remainingOf(uuid: UUID): Long = transaction(db) {
        exec("SELECT remaining_seconds FROM ghosts WHERE player_uuid = '$uuid'") { rs -> rs.next(); rs.getLong(1) }!!
    }

    val uuid = UUID.randomUUID()

    // legacy fixture: old schema, two rows for one player; newer row (higher rowid) has 9
    transaction(db) {
        exec(
            "CREATE TABLE ghosts (" +
                "player_uuid BINARY(16) NOT NULL, death_world TEXT NOT NULL, " +
                "death_x DOUBLE PRECISION NOT NULL, death_y DOUBLE PRECISION NOT NULL, death_z DOUBLE PRECISION NOT NULL, " +
                "respawn_word TEXT NOT NULL, respawn_x DOUBLE PRECISION NOT NULL, respawn_y DOUBLE PRECISION NOT NULL, " +
                "respawn_z DOUBLE PRECISION NOT NULL, remaining_seconds BIGINT NOT NULL, expires_at BIGINT NULL)"
        )
        exec("INSERT INTO ghosts (player_uuid, death_world, death_x, death_y, death_z, respawn_word, respawn_x, respawn_y, respawn_z, remaining_seconds, expires_at) VALUES ('$uuid', 'world', 1.0, 2.0, 3.0, 'world', 4.0, 5.0, 6.0, 5, NULL)")
        exec("INSERT INTO ghosts (player_uuid, death_world, death_x, death_y, death_z, respawn_word, respawn_x, respawn_y, respawn_z, remaining_seconds, expires_at) VALUES ('$uuid', 'world', 1.0, 2.0, 3.0, 'world', 4.0, 5.0, 6.0, 9, NULL)")
    }

    GhostsPkMigration.migrateIfNeeded(db)

    check(ddl().contains("PRIMARY KEY")) { "ghosts DDL has no PRIMARY KEY after migration" }
    check(countRows(uuid) == 1) { "expected 1 row after dedup, got ${countRows(uuid)}" }
    check(remainingOf(uuid) == 9L) { "expected the most recent row (9) to survive, got ${remainingOf(uuid)}" }

    GhostsPkMigration.migrateIfNeeded(db)
    check(countRows(uuid) == 1 && remainingOf(uuid) == 9L) { "second migration run changed data" }

    // the production upsert must now target the PK
    transaction(db) {
        GhostTable.upsert { row ->
            row[GhostTable.playerUuid] = uuid
            row[GhostTable.deathWorld] = "world"
            row[GhostTable.deathX] = 1.0
            row[GhostTable.deathY] = 2.0
            row[GhostTable.deathZ] = 3.0
            row[GhostTable.respawnWorld] = "world"
            row[GhostTable.respawnX] = 4.0
            row[GhostTable.respawnY] = 5.0
            row[GhostTable.respawnZ] = 6.0
            row[GhostTable.remainingSeconds] = 42
            row[GhostTable.expiresAt] = null
        }
    }
    check(countRows(uuid) == 1) { "upsert duplicated the row: ${countRows(uuid)}" }
    check(remainingOf(uuid) == 42L) { "upsert did not update remaining_seconds" }

    println("DB CHECK PASSED")
}
```

- [ ] **Step 2: Run the check to verify it fails**

Run: `./gradlew build --no-daemon`
Expected: compile FAIL — `GhostsPkMigration` unresolved (the feature is missing; this is the RED).

- [ ] **Step 3: Add the PK to `GhostTable`**

In `GhostTable.kt`: delete the `.index()` call on `playerUuid` (keep the property), and add:

```kotlin
override val primaryKey = PrimaryKey(playerUuid)
```

- [ ] **Step 4: Implement `GhostsPkMigration.kt`**

```kotlin
package org.firestorm.deathproRemake.storage.database

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

// Bukkit-free so it can run in standalone checks. Rebuilds `ghosts` with a primary
// key when the existing table lacks one (SQLite cannot ADD PRIMARY KEY in place).
// Keeps each player's most recent row (highest rowid) when deduplicating.
object GhostsPkMigration {

    // Column names must match GhostTable verbatim, including respawn_word, so the
    // renamed table matches Exposed's expectations on the next boot.
    private object GhostsNew : Table("ghosts_new") {
        val playerUuid = javaUUID("player_uuid")
        val deathWorld = text("death_world")
        val deathX = double("death_x")
        val deathY = double("death_y")
        val deathZ = double("death_z")
        val respawnWorld = text("respawn_word")
        val respawnX = double("respawn_x")
        val respawnY = double("respawn_y")
        val respawnZ = double("respawn_z")
        val remainingSeconds = long("remaining_seconds")
        val expiresAt = long("expires_at").nullable()

        override val primaryKey = PrimaryKey(playerUuid)
    }

    fun migrateIfNeeded(db: Database) {
        val ddl = transaction(db) {
            exec("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'ghosts'") { rs ->
                if (rs.next()) rs.getString(1) else null
            }
        }
        // Absent table: fresh database, SchemaUtils.create makes it with the PK.
        if (ddl == null || ddl.contains("PRIMARY KEY")) return

        transaction(db) {
            exec("DROP TABLE IF EXISTS ghosts_new")
            SchemaUtils.create(GhostsNew)
            exec(
                "INSERT OR IGNORE INTO ghosts_new " +
                    "(player_uuid, death_world, death_x, death_y, death_z, respawn_word, respawn_x, respawn_y, respawn_z, remaining_seconds, expires_at) " +
                    "SELECT player_uuid, death_world, death_x, death_y, death_z, respawn_word, respawn_x, respawn_y, respawn_z, remaining_seconds, expires_at " +
                    "FROM ghosts ORDER BY rowid DESC"
            )
            exec("DROP TABLE ghosts")
            exec("ALTER TABLE ghosts_new RENAME TO ghosts")
        }
    }
}
```

- [ ] **Step 5: Build and run the check (GREEN)**

Run:
```bash
./gradlew build --no-daemon
CP=build/classes/kotlin/main:$(find ~/.gradle/caches/modules-2/files-2.1 \( -name 'exposed-core-1.3.0.jar' -o -name 'exposed-jdbc-1.3.0.jar' -o -name 'sqlite-jdbc-3.53.2.0.jar' -o -name 'kotlin-stdlib-2.4.0.jar' -o -name 'kotlin-stdlib-jdk8-*.jar' -o -name 'kotlin-reflect-2.4.0.jar' \) | tr '\n' ':')
java -cp "$CP" org.firestorm.deathproRemake.storage.database.DbCheckKt
```
Expected: `DB CHECK PASSED`. If a `ClassNotFoundException` names a stdlib artifact, widen the `find` to that artifact and re-run.

- [ ] **Step 6: Delete the check file and commit**

```bash
rm src/main/kotlin/org/firestorm/deathproRemake/storage/database/DbCheck.kt
git add AGENTS.md docs/superpowers/specs/2026-12-04-database-facade-design.md src/main/kotlin/org/firestorm/deathproRemake/storage/database/GhostsPkMigration.kt src/main/kotlin/org/firestorm/deathproRemake/storage/database/table/GhostTable.kt
git commit -m "fix: add ghosts primary key with deduplicating migration"
```

### Task 2: Db facade and plugin wiring

**Files:**
- Create: `src/main/kotlin/org/firestorm/deathproRemake/storage/database/Db.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/DeathproRemake.kt`
- (Delete of `DatabaseManager.kt`/`DbExecutor.kt` waits for Task 3 — other files still reference `DbExecutor`.)

**Interfaces:**
- Consumes: `GhostsPkMigration.migrateIfNeeded(db: Database)` from Task 1.
- Produces, consumed by Task 3: `Db.connect(plugin: JavaPlugin)`, `fun <T> query(block: () -> T): T`, `fun <T> queryOnMain(block: () -> T): T`, `fun async(block: () -> Unit)`, `fun shutdown()`, `fun awaitTermination(timeout: Long, unit: TimeUnit)`.

- [ ] **Step 1: Implement `Db.kt`**

```kotlin
package org.firestorm.deathproRemake.storage.database

import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin
import org.firestorm.deathproRemake.common.extension.clogger
import org.firestorm.deathproRemake.storage.database.table.CorpseTable
import org.firestorm.deathproRemake.storage.database.table.GhostTable
import org.firestorm.deathproRemake.storage.database.table.PendingDeathTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Owns the database connection and the threading rule: reads are blocking (and warn
// if made on the main thread), writes are fire-and-forget on the single DB thread.
object Db {
    lateinit var database: Database
        private set

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "deathpro-db").apply { isDaemon = true }
    }

    fun connect(plugin: JavaPlugin) {
        val dbFile = File(plugin.dataFolder, "deathpro.db")
        if (!plugin.dataFolder.exists()) plugin.dataFolder.mkdirs()

        database = Database.connect(
            url = "jdbc:sqlite:${dbFile.absolutePath}?journal_mode=WAL&busy_timeout=5000",
            driver = "org.sqlite.JDBC",
        )

        GhostsPkMigration.migrateIfNeeded(database)

        transaction(database) {
            SchemaUtils.create(CorpseTable, PendingDeathTable, GhostTable)

            // Adds new columns to tables that already exist
            SchemaUtils.addMissingColumnsStatements(CorpseTable, PendingDeathTable, GhostTable)
                .forEach { exec(it) }
        }
    }

    fun <T> query(block: () -> T): T {
        if (Bukkit.isPrimaryThread()) {
            clogger.info("blocking DB call on the main thread; use Db.async or Db.queryOnMain")
        }
        return transaction { block() }
    }

    // Escape hatch for startup and shutdown paths that must run before the executor exists.
    fun <T> queryOnMain(block: () -> T): T = transaction { block() }

    fun async(block: () -> Unit) {
        executor.execute {
            try {
                block()
            } catch (e: Exception) {
                clogger.info("failed to execute db task", e)
            }
        }
    }

    fun shutdown() {
        executor.shutdown()
    }

    fun awaitTermination(timeout: Long, unit: TimeUnit) {
        executor.awaitTermination(timeout, unit)
    }
}
```

- [ ] **Step 2: Wire `DeathproRemake.kt`**

- Import `Db` (and drop the `DatabaseManager` import); `DatabaseManager(this).connect()` becomes `Db.connect(this)`.
- `loadAllGhostsIntoCache()` body becomes:

```kotlin
val uuids = Db.queryOnMain {
    GhostTable.select(GhostTable.playerUuid).map { it[GhostTable.playerUuid] }
}
uuids.forEach(GhostCache::add)
```

(drop the now-unused `transaction`/`select` imports that belonged to the old body; keep the `GhostTable.select` import itself)

- `onDisable`: `DbExecutor.shutdown()` becomes `Db.shutdown()`; `DbExecutor.awaitTermination(5, TimeUnit.SECONDS)` becomes `Db.awaitTermination(5, TimeUnit.SECONDS)`.

- [ ] **Step 3: Build and grep**

Run:
```bash
./gradlew build --no-daemon
rg -n "DatabaseManager" src/main/kotlin || echo "DatabaseManager: gone"
```
Expected: BUILD SUCCESSFUL; `DatabaseManager: gone`. (`DbExecutor` references remain until Task 3.)

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "feat: add Db facade for connection and threading"
```

### Task 3: Self-threading repositories and call sites

**Files:**
- Modify: `repository/GhostRepository.kt`, `repository/CorpseRepository.kt`, `repository/PendingDeathInvRepository.kt`, `model/GhostState.kt`
- Modify: `service/GhostService.kt`, `service/CorpseService.kt`, `eventlistener/OnQuitListener.kt`, `eventlistener/OnDeathListener.kt`, `eventlistener/OnJoinListener.kt`, `DeathproRemake.kt`
- Delete: `storage/database/DatabaseManager.kt`, `storage/database/DbExecutor.kt`

**Interfaces:**
- Consumes: `Db` (Task 2), `GhostsPkMigration`/`GhostTable` PK (Task 1).
- Produces (final API):
  - `GhostRepository.get(uuid: UUID): GhostState?`, `insert(state: GhostState)`, `delete(uuid: UUID)`, `updateRemaining(uuid: UUID, seconds: Long)`, `flush(snapshot: Map<UUID, Long>)` (async), `flushNow(snapshot: Map<UUID, Long>)` (blocking, for `onDisable`)
  - `CorpseRepository.insert(state: CorpseState)`, `loadActive(): List<CorpseState>`, `delete(corpseId: Int)`, `updateRemainingSeconds(corpseId: Int, playerUuid: UUID, seconds: Long)`, `updateRemainingSecondsBatch(rows: List<Triple<Int, UUID, Long>>)` (blocking read + async writes)
  - `PendingDeathInvRepository.store(uuid: UUID, bytes: ByteArray)` (async), `load(uuid: UUID): ByteArray?` (blocking), `remove(uuid: UUID)` (blocking)

- [ ] **Step 1: Rewrite `GhostRepository.kt`**

Rules for every method: reads use `Db.query { ... }`; writes use `Db.async { transaction { ... } }`; row mapping stays as the existing private `ResultRow` extension but takes `uuid` instead of `player`; no `GhostCache` calls remain; the unused `exists()` is deleted if `rg` confirms no callers.

- `get(uuid)`: same select + mapping as today, `playerName` no longer set.
- `insert(state)`: `Db.async { transaction { GhostTable.upsert { ... } } }` with the existing column assignments.
- `delete(uuid)`: `Db.async { transaction { GhostTable.deleteWhere { ... } } }` (no `GhostCache.remove`).
- `updateRemaining(uuid, seconds)`: `Db.async { transaction { GhostTable.update( where = { GhostTable.playerUuid eq uuid } ) { it[remainingSeconds] = seconds } } }`.
- `flush(snapshot)`: `Db.async { transaction { snapshot.forEach { (uuid, secs) -> ... } } }`.
- `flushNow(snapshot)`: `Db.queryOnMain { snapshot.forEach { (uuid, secs) -> ... } }` (same body as `flush`).

- [ ] **Step 2: Drop `playerName` from `GhostState` and `CorpseRepository` threading**

- `model/GhostState.kt`: delete the `playerName` property.
- `service/GhostService.kt` line 33: remove `playerName = player.name,` from the `GhostState(...)` construction.
- `CorpseRepository`: `insert`, `delete`, `updateRemainingSeconds`, `updateRemainingSecondsBatch` become `Db.async { transaction { ... } }` with existing bodies; `loadActive()` becomes `Db.query { ... }` (same body).

- [ ] **Step 3: Rewrite `PendingDeathInvRepository.kt`**

```kotlin
object PendingDeathInvRepository {

    fun store(playerUuid: UUID, bytes: ByteArray) = Db.async {
        transaction {
            PendingDeathTable.upsert {
                it[PendingDeathTable.playerUuid] = playerUuid
                it[inventories] = bytes
                it[createdAt] = System.currentTimeMillis()
            }
        }
    }

    fun load(playerUuid: UUID): ByteArray? = Db.query {
        PendingDeathTable
            .selectAll()
            .where { PendingDeathTable.playerUuid eq playerUuid }
            .firstOrNull()
            ?.get(PendingDeathTable.inventories)
    }

    fun remove(playerUuid: UUID) = Db.query {
        PendingDeathTable.deleteWhere { PendingDeathTable.playerUuid eq playerUuid }
    }
}
```

- [ ] **Step 4: Update `GhostService.kt`**

- `enterGhostMode`: after `GhostRepository.insert(ghostState)` add `GhostCache.add(player.uniqueId)`; remove `playerName = player.name,` from the state construction.
- `restoreGhostMode`: keep ONE `Db.async { ... }`; inside it call `GhostRepository.get(playerUuid)` (blocking, no warn on the DB thread), then the existing `scheduler.runTask` hop; inside the main-thread runnable, drop the `GhostTaskManager.isActive/add/update` triplication to:

```kotlin
if (!GhostTaskManager.isActive(playerUuid)) {
    val task = startCountdown(player, state)
    GhostTaskManager.add(playerUuid, task.taskId)
}
```

- `exitGhostMode`: keep ONE `Db.async { ... }` calling `GhostRepository.get(uuid)`, then the `scheduler.runTask` hop into `finishGhostMode`.
- `finishGhostMode`: `GhostRepository.delete(playerUuid)` then `GhostCache.remove(playerUuid)`; the inventory block stays ONE `Db.async { ... }` calling `PendingDeathInvRepository.load(playerUuid)` then `PendingDeathInvRepository.remove(playerUuid)` in the same task, then the `scheduler.runTask` hop. (Review Focus 4.)
- `startCountdown`: the two `DbExecutor.submit { GhostRepository.updateRemainingSeconds(...) }` calls become `GhostRepository.updateRemaining(uuid, live)` / `GhostRepository.updateRemaining(uuid, snapshot)`.
- Drop the `DbExecutor` import.

- [ ] **Step 5: Update `CorpseService.kt`**

- `spawnCorpse`: `DbExecutor.submit { CorpseRepository.insert(corpse) }` becomes `CorpseRepository.insert(corpse)`.
- `restoreCorpse`: keep its ONE `Db.async { ... }` wrapper; inside, `CorpseRepository.loadActive()` and `DbExecutor.submit { CorpseRepository.delete(...) }` become plain `CorpseRepository.delete(...)` calls. (Review Focus 5.)
- `startDestroyEntity`: `CorpseRepository.delete(corpseId)` stays as-is (now async inside the repository).
- Drop the `DbExecutor` import.

- [ ] **Step 6: Update listeners and shutdown**

- `OnQuitListener`: `DbExecutor.submit { GhostRepository.updateRemainingSeconds(uuid, seconds) }` becomes `GhostRepository.updateRemaining(uuid, seconds)`; drop the `DbExecutor` import. `saveCorpseData` bodies keep their call sites (the shutdown-time main-thread `loadActive` warning is spec-accepted).
- `OnDeathListener`: inside the `keepInventory == true` block, serialize on the main thread and store asynchronously:

```kotlin
val playerInv = player.inventory.contents.map { it?.clone() }.toTypedArray()
PendingDeathInvRepository.store(player.uniqueId, ItemStack.serializeItemsAsBytes(playerInv))
```

(replacing the old `PendingDeathInvRepository.insert(player.uniqueId, playerInv)` call; the drops/clear lines stay)
- `OnJoinListener`: delete the unused `GhostRepository` import.
- `DeathproRemake.kt` `onDisable`: `GhostRepository.flushRemaining(it)` becomes `GhostRepository.flushNow(it)`.
- Delete `storage/database/DatabaseManager.kt` and `storage/database/DbExecutor.kt`.

- [ ] **Step 7: Build and grep gates (Review Focus 4 + 5)**

Run:
```bash
./gradlew build --no-daemon
rg -n "DbExecutor|DatabaseManager" src/main/kotlin || echo "old layer: gone"
rg -n "transaction\s*\{" src/main/kotlin --glob '!**/storage/database/**' --glob '!**/repository/**' || echo "transactions: centralized"
sed -n '/fun finishGhostMode/,/^    }/p' src/main/kotlin/org/firestorm/deathproRemake/service/GhostService.kt | grep -c "Db.async"
```
Expected: BUILD SUCCESSFUL; `old layer: gone`; `transactions: centralized`; the `finishGhostMode` grep prints `1` (the inventory block's wrapper; `delete` is self-threading inside the repository).

- [ ] **Step 8: Commit**

```bash
git add -A
git commit -m "feat: make repositories self-threading over the Db facade"
```

### Task 4: Full verification pass

**Files:**
- Create (throwaway, deleted before commit): `DbCheck.kt` exactly as Task 1 Step 1.

**Interfaces:**
- Consumes: the final build.
- Produces: evidence for the spec's Verification section.

- [ ] **Step 1: Build and standalone checks (Review Focus 1, 2, 3)**

```bash
./gradlew build --no-daemon
```
Re-add `DbCheck.kt` (Task 1 Step 1 content), build, run the `java -cp` command from Task 1 Step 5. Expected: `DB CHECK PASSED` (migration dedup, idempotency, PK-targeted upsert). Then delete `DbCheck.kt`.

- [ ] **Step 2: Grep gates**

```bash
rg -n "DbExecutor|DatabaseManager" src/main/kotlin || echo "old layer: gone"
rg -n "transaction\s*\{" src/main/kotlin --glob '!**/storage/database/**' --glob '!**/repository/**' || echo "transactions: centralized"
```
Expected: both "gone" / "centralized" lines.

- [ ] **Step 3: Jar checks**

```bash
echo "exposed_relocated=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'libs/exposed')"
echo "exposed_unrelocated=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'org/jetbrains/exposed' || true)"
unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -cE 'DbExecutor|DatabaseManager' || echo "old classes: gone"
```
Expected: `exposed_relocated` > 0, `exposed_unrelocated` = 0, `old classes: gone`.

- [ ] **Step 4: Report**

Summarize all evidence, list the runtime behaviors deferred to the user's own server (ghost write/restore/expire cycle, warning visibility), and hand over the checklist:

1. Deploy to your server; on first boot expect at most one "migrating ghosts table"-class change (check `deathpro.db` has `PRIMARY KEY` in the ghosts DDL).
2. Die, quit mid-ghost, rejoin, let the countdown expire, die again; confirm one `ghosts` row per player afterwards (`SELECT player_uuid, COUNT(*) FROM ghosts GROUP BY 1` via any sqlite tool, or just confirm the plugin behaves).

- [ ] **Step 5: Commit (only if anything needed fixing)**

```bash
git add -A
git commit -m "fix: address verification findings"
```

---

## Self-review notes

- Spec coverage: facade (T2), PK + migration (T1), repository threading + cache move + call sites + deletions (T3), all six spec verification items (T1/T3/T4; item 6 explicitly deferred to the user per the no-server rule).
- The check file is throwaway and never committed; it references only `GhostTable` + `GhostsPkMigration`, both Bukkit-free, so it runs without Paper.
- Task 2 deliberately leaves `DatabaseManager.kt`/`DbExecutor.kt` in place so the tree compiles; Task 3 deletes them last.
