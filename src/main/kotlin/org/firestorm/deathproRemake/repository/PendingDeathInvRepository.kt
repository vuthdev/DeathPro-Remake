package org.firestorm.deathproRemake.repository

import org.firestorm.deathproRemake.storage.database.Db
import org.firestorm.deathproRemake.storage.database.table.PendingDeathTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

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
