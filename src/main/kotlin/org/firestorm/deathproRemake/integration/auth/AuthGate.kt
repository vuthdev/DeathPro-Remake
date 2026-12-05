package org.firestorm.deathproRemake.integration.auth

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.common.extension.isGhost
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AuthGate(private val plugin: DeathproRemake) {
    private val hooks: List<AuthHook> = listOf(AuthMeHook(plugin), NLoginHook())
    private val pending = ConcurrentHashMap.newKeySet<UUID>()

    fun isEnabled(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.any { it.isPresent() }

    fun shouldDefer(player: Player): Boolean =
        isEnabled() && hooks.none { it.isPresent() && isAuthenticated(it, player) }

    private fun isAuthenticated(hook: AuthHook, player: Player): Boolean =
        runCatching { hook.isAuthenticated(player) }.getOrDefault(false)

    fun markPending(uuid: UUID) {
        pending.add(uuid)
    }

    fun clear(uuid: UUID) {
        pending.remove(uuid)
    }

    fun isPending(uuid: UUID): Boolean = pending.contains(uuid)

    fun clearAll() {
        pending.clear()
    }

    /** Called by the nLogin authentication event listener when a player finishes authenticating. Restores ghost mode and corpse immediately if the player was waiting in the pending queue. */
    fun onAuthenticated(player: Player) {
        val uuid = player.uniqueId
        if (!isPending(uuid)) return

        clear(uuid)
        if (player.isOnline && player.isGhost()) {
            plugin.ghostService.restoreGhostMode(player)
            plugin.corpseService.restoreCorpse(player)
        }
    }

    fun tick() {
        pending.toList().forEach { uuid ->
            val player = Bukkit.getPlayer(uuid) ?: run {
                clear(uuid)
                return@forEach
            }

            if (shouldDefer(player)) return@forEach

            clear(uuid)
            if (player.isOnline && player.isGhost()) {
                plugin.ghostService.restoreGhostMode(player)
                plugin.corpseService.restoreCorpse(player)
            }
        }
    }
}
