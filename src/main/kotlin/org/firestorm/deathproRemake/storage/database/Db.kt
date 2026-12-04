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
                // ERROR because a failed write can mean real data loss (e.g. a
                // pending-inventory save that never landed before the drops were cleared).
                clogger.error("db task failed", e)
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
