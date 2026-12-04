
package org.firestorm.deathproRemake.storage.database

import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.storage.database.table.CorpseTable
import org.firestorm.deathproRemake.storage.database.table.GhostTable
import org.firestorm.deathproRemake.storage.database.table.PendingDeathTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.io.File
import java.sql.Connection

class DatabaseManager(private val plugin: DeathproRemake) {

    lateinit var database: Database
        private set

    fun connect() {
        val dbFile = File(plugin.dataFolder, "deathpro.db")

        if (!plugin.dataFolder.exists()) {
            plugin.dataFolder.mkdirs()
        }

        database = Database.connect(
            url = "jdbc:sqlite:${dbFile.absolutePath}?journal_mode=WAL&busy_timeout=5000",
            driver = "org.sqlite.JDBC",
        )

        transaction(
            transactionIsolation = Connection.TRANSACTION_SERIALIZABLE,
            db = database,
        ) {
            // Creates missing tables, including expires_at on new databases.
            SchemaUtils.create(
                CorpseTable,
                PendingDeathTable,
                GhostTable,
            )

            // Adds new columns to tables that already exist
            val statements = SchemaUtils.addMissingColumnsStatements(
                CorpseTable,
                PendingDeathTable,
                GhostTable
            )
            statements.forEach {
                plugin.logger.info("Migrating: $it")
                exec(it)
            }
        }
    }
}
