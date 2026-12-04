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
