package org.firestorm.deathproRemake.repository

import org.firestorm.deathproRemake.model.CorpseState
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

// Live corpses, so corpses can be re-sent whenever a viewer's client loads their chunk.
// Packet entities are forgotten by the client on chunk unload or world change.
object CorpseRegistry {
    val corpses = ChunkIndex<CorpseState>()
    val sentTeams = SentTeams()

    fun add(corpse: CorpseState) {
        val location = corpse.location
        val world = location.world ?: return
        corpses.put(corpse.corpseId, world.name, location.x, location.z, corpse)
    }

    fun clear() {
        corpses.clear()
        sentTeams.clear()
    }
}

class ChunkIndex<T> {
    private data class Placed<T>(val value: T, val world: String, val chunkX: Int, val chunkZ: Int)

    private val entries = ConcurrentHashMap<Int, Placed<T>>()

    fun put(id: Int, world: String, x: Double, z: Double, value: T) {
        entries[id] = Placed(value, world, chunkOf(x), chunkOf(z))
    }

    fun remove(id: Int): T? = entries.remove(id)?.value

    fun contains(id: Int): Boolean = entries.containsKey(id)

    fun clear() = entries.clear()

    // Linear scan: live corpses number in the tens, so a spatial map is not worth it.
    fun inChunk(world: String, chunkX: Int, chunkZ: Int): List<T> =
        entries.values
            .filter { it.world == world && it.chunkX == chunkX && it.chunkZ == chunkZ }
            .map { it.value }

    companion object {
        fun chunkOf(blockCoord: Double): Int = floor(blockCoord).toInt() shr 4
    }
}

// The name-hiding team is scoreboard state that survives chunk unloads and world
// changes on the client, and creating it twice is an error, so send it once per viewer.
class SentTeams {
    private val byViewer = ConcurrentHashMap<UUID, MutableSet<Int>>()

    fun markSent(viewer: UUID, corpseId: Int): Boolean =
        byViewer.computeIfAbsent(viewer) { ConcurrentHashMap.newKeySet() }.add(corpseId)

    fun removeCorpse(corpseId: Int): Set<UUID> =
        byViewer.filter { (_, ids) -> ids.remove(corpseId) }.keys.toSet()

    fun clearViewer(viewer: UUID) {
        byViewer.remove(viewer)
    }

    fun clear() = byViewer.clear()
}
