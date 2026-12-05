package org.firestorm.deathproRemake.integration.auth

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.common.extension.isGhost
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AuthGate(private val plugin: DeathproRemake) {
    private val hooks: List<AuthHook> = listOf(AuthMeHook(plugin), NLoginHook())
    // pending: UUID -> timestamp (millis) when shouldDefer() first returned false.
    // 0L = still deferring (waiting for authentication)
    private val pending = ConcurrentHashMap<UUID, Long>()

    fun isEnabled(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.any { it.isPresent() }

    fun shouldDefer(player: Player): Boolean =
        isEnabled() && hooks.none { it.isPresent() && isAuthenticated(it, player) }

    private fun isAuthenticated(hook: AuthHook, player: Player): Boolean =
        runCatching { hook.isAuthenticated(player) }.getOrDefault(false)

    fun markPending(uuid: UUID) {
        pending[uuid] = 0L
    }

    fun clear(uuid: UUID) {
        pending.remove(uuid)
    }

    fun isPending(uuid: UUID): Boolean = pending.containsKey(uuid)

    fun clearAll() {
        pending.clear()
    }

    /** Called by the nLogin authentication event listener when a player finishes authenticating. Records the authentication time so tick() can restore after the configured delay. */
    fun onAuthenticated(player: Player) {
        val uuid = player.uniqueId
        val current = pending[uuid] ?: return
        if (current == 0L) {
            pending[uuid] = System.currentTimeMillis()
        }
    }

    fun tick() {
        val delayMillis = plugin.deathProConfig.auth.delaySeconds.toLong() * 1000L
        for ((uuid, authTime) in pending.entries.toList()) {
            val player = Bukkit.getPlayer(uuid) ?: run {
                clear(uuid)
                continue
            }

            if (shouldDefer(player)) {
                // Player is still not authenticated - reset auth time
                if (authTime != 0L) {
                    pending[uuid] = 0L
                }
                continue
            }

            // Player is considered authenticated
            val startTime = if (authTime == 0L) System.currentTimeMillis() else authTime
            pending[uuid] = startTime

            // Wait for the delay to give login plugins time to close their GUI
            if (System.currentTimeMillis() - startTime >= delayMillis) {
                clear(uuid)
                if (player.isOnline && player.isGhost()) {
                    plugin.ghostService.restoreGhostMode(player)
                    plugin.corpseService.restoreCorpse(player)
                }
            }
        }
    }
}
