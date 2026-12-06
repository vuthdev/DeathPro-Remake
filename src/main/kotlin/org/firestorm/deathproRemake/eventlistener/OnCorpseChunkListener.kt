package org.firestorm.deathproRemake.eventlistener

import io.papermc.paper.event.packet.PlayerChunkLoadEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.player.PlayerQuitEvent
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.base.BaseListener
import org.firestorm.deathproRemake.repository.CorpseRegistry

// Covers join, teleport, world change and walking back into view distance:
// each one makes the client load the corpse's chunk again.
class OnCorpseChunkListener(private val p: DeathproRemake) : BaseListener(p) {

    @EventHandler
    fun onPlayerChunkLoad(e: PlayerChunkLoadEvent) {
        p.corpseService.showCorpsesInChunk(e.player, e.chunk)
    }

    @EventHandler
    fun onQuit(e: PlayerQuitEvent) {
        CorpseRegistry.sentTeams.clearViewer(e.player.uniqueId)
    }
}
