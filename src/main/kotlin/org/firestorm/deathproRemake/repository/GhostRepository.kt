package org.firestorm.deathproRemake.repository

import org.bukkit.Bukkit
import org.bukkit.Location
import org.firestorm.deathproRemake.model.GhostState
import org.firestorm.deathproRemake.storage.database.Db
import org.firestorm.deathproRemake.storage.database.table.GhostTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

object GhostRepository {

    fun get(uuid: UUID): GhostState? = Db.query {
        val data = GhostTable
            .selectAll()
            .where { GhostTable.playerUuid eq uuid }
            .firstOrNull()
            ?: return@query null

        val deathWorldName = data.getOrNull(GhostTable.deathWorld) ?: "world"
        val deathX = data[GhostTable.deathX]
        val deathY = data[GhostTable.deathY]
        val deathZ = data[GhostTable.deathZ]

        val respawnWorldName = data.getOrNull(GhostTable.respawnWorld) ?: "world"
        val respawnX = data[GhostTable.respawnX]
        val respawnY = data[GhostTable.respawnY]
        val respawnZ = data[GhostTable.respawnZ]

        val deathWorld = Bukkit.getWorld(deathWorldName)
        val respawnWorld = Bukkit.getWorld(respawnWorldName)

        GhostState(
            playerUuid = uuid,
            deathLocation = Location(
                deathWorld,
                deathX,
                deathY,
                deathZ
            ),
            respawnLocation = Location(
                respawnWorld,
                respawnX,
                respawnY,
                respawnZ
            ),
            remainingSeconds = data[GhostTable.remainingSeconds],
            expiresAt = data[GhostTable.expiresAt]
        )
    }

    fun insert(state: GhostState) = Db.async {
        transaction {
            GhostTable.upsert {
                it[playerUuid] = state.playerUuid
                it[deathWorld] = state.deathLocation.world.name
                it[deathX] = state.deathLocation.x
                it[deathY] = state.deathLocation.y
                it[deathZ] = state.deathLocation.z
                it[respawnWorld] = state.respawnLocation.world.name
                it[respawnX] = state.respawnLocation.x
                it[respawnY] = state.respawnLocation.y
                it[respawnZ] = state.respawnLocation.z
                it[remainingSeconds] = state.remainingSeconds
                it[expiresAt] = state.expiresAt
            }
        }
    }

    fun delete(uuid: UUID) = Db.async {
        transaction {
            GhostTable.deleteWhere { GhostTable.playerUuid eq uuid }
        }
    }

    fun updateRemaining(uuid: UUID, seconds: Long) = Db.async {
        transaction {
            GhostTable.update(where = { GhostTable.playerUuid eq uuid }) {
                it[remainingSeconds] = seconds
            }
        }
    }

    fun flush(snapshot: Map<UUID, Long>) = Db.async {
        transaction {
            snapshot.forEach { (uuid, secs) ->
                GhostTable.update({ GhostTable.playerUuid eq uuid }) {
                    it[remainingSeconds] = secs
                }
            }
        }
    }

    fun flushNow(snapshot: Map<UUID, Long>) = Db.queryOnMain {
        snapshot.forEach { (uuid, secs) ->
            GhostTable.update({ GhostTable.playerUuid eq uuid }) {
                it[remainingSeconds] = secs
            }
        }
    }
}
