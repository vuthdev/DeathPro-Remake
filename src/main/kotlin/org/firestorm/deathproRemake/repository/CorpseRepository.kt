package org.firestorm.deathproRemake.repository

import org.bukkit.Bukkit
import org.bukkit.Location
import org.firestorm.deathproRemake.common.utils.EquipmentSerializer
import org.firestorm.deathproRemake.model.CorpseState
import org.firestorm.deathproRemake.model.NpcSkinData
import org.firestorm.deathproRemake.storage.database.Db
import org.firestorm.deathproRemake.storage.database.table.CorpseTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.min
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

object CorpseRepository {

    fun insert(state: CorpseState) = Db.async {
        transaction {
            CorpseTable.upsert {
                it[corpseId] = state.corpseId
                it[playerUuid] = state.playerUuid
                it[playerName] = state.playerName
                it[world] = state.location.world?.name ?: "world"
                it[x] = state.location.x
                it[y] = state.location.y
                it[z] = state.location.z
                it[skinTexture] = state.skin.skinTexture
                it[skinSignature] = state.skin.skinSignature
                it[remainingSeconds] = state.remainingSeconds
                it[spawnedAt] = state.spawnedAt
                it[expiresAt] = state.expiresAt

                // convert to json
                it[equipmentJson] = EquipmentSerializer.toJson(state.equipment)
            }
        }
    }

    fun updateRemainingSeconds(corpseId: Int, playerUuid: UUID, seconds: Long) = Db.async {
        transaction {
            CorpseTable.update( { (CorpseTable.corpseId eq corpseId) and (CorpseTable.playerUuid eq playerUuid) } ) {
                it[remainingSeconds] = seconds
            }
        }
    }

    fun updateRemainingSecondsBatch(rows: List<Triple<Int, UUID, Long>>) = Db.async {
        transaction {
            rows.forEach { (corpseId, playerUuid, seconds) ->
                CorpseTable.update({ (CorpseTable.corpseId eq corpseId) and (CorpseTable.playerUuid eq playerUuid) }) {
                    it[remainingSeconds] = seconds
                }
            }
        }
    }

    fun delete(corpseId: Int) = Db.async {
        transaction {
            CorpseTable.deleteWhere {
                CorpseTable.corpseId eq corpseId
            }
        }
    }

    fun deleteExpired() = Db.async {
        transaction {
            CorpseTable.deleteWhere {
                remainingSeconds lessEq 0
            }
        }
    }

    // Blocking on purpose: runs at startup, before any new corpse can take an id.
    fun lowestIdOnMain(): Int? = Db.queryOnMain {
        val lowest = CorpseTable.corpseId.min()
        CorpseTable.select(lowest).singleOrNull()?.get(lowest)
    }

    fun loadActive(): List<CorpseState> = Db.query {
        CorpseTable.selectAll()
            .where { CorpseTable.remainingSeconds greater 0 }
            .mapNotNull { runCatching { it.toCorpseState() }.getOrNull() }
    }

    /*
     ==============================
     ====== PRIVATE FUNCTION ======
     ==============================
     */

    private fun ResultRow.toCorpseState(): CorpseState? {
        val world = Bukkit.getWorld(this[CorpseTable.world]) ?: return null
        return CorpseState(
            corpseId = this[CorpseTable.corpseId],
            playerName = this[CorpseTable.playerName],
            playerUuid = this[CorpseTable.playerUuid],
            location = Location(
                world,
                this[CorpseTable.x],
                this[CorpseTable.y],
                this[CorpseTable.z]
            ),
            skin = NpcSkinData(
                skinTexture = this[CorpseTable.skinTexture],
                skinSignature = this[CorpseTable.skinSignature]
            ),
            remainingSeconds = this[CorpseTable.remainingSeconds],
            spawnedAt = this[CorpseTable.spawnedAt],
            equipment = EquipmentSerializer.fromJson(this[CorpseTable.equipmentJson]),
            expiresAt = this[CorpseTable.expiresAt],
        )
    }
}