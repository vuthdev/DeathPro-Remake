package org.firestorm.deathproRemake.integration.auth

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.common.extension.clogger
import org.firestorm.deathproRemake.common.extension.color
import org.firestorm.deathproRemake.common.extension.isGhost
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AuthGate(private val plugin: DeathproRemake) {
    private val hooks: List<AuthHook> = listOf(AuthMeHook(plugin), NLoginHook())
    // pending: UUID -> timestamp (millis) when shouldDefer() first returned false.
    // 0L = still deferring (waiting for authentication)
    private val pending = ConcurrentHashMap<UUID, Long>()

    // Maximum time to wait for authentication before forcing restore (milliseconds)
    private val maxDeferMillis = 30_000L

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

    /** Called by the nLogin authentication event listener when a player finishes authenticating. Restores ghost mode and corpse immediately. */
    fun onAuthenticated(player: Player) {
        val uuid = player.uniqueId
        val current = pending[uuid] ?: return
        if (current == 0L) {
            pending[uuid] = System.currentTimeMillis()
        }
        clogger.debug("AuthGate.onAuthenticated(${player.name}) - auth time recorded")
    }

    /**
     * Returns true if auth is enabled but no local auth plugin is present (misconfigured proxy setup).
     */
    fun isAuthMisconfigured(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.none { it.isPresent() }

    /**
     * Checks if auth is enabled in config but no local auth plugin (nLogin/AuthMe)
     * is present on this server. Logs a console warning.
     */
    fun warnIfAuthOnProxy(): Boolean {
        if (!plugin.deathProConfig.auth.enabled) return false
        val localAuthPresent = hooks.any { it.isPresent() }
        if (!localAuthPresent) {
            val hookNames = hooks.map { it.pluginName }.joinToString(", ")
            clogger.warn("&c[AuthProxyWarning]&f Auth gate is enabled but no local auth plugin found ({$hookNames}).".color())
            clogger.warn("&c[AuthProxyWarning]&f If nLogin/AuthMe is running on a proxy (Velocity/Bungee), ghost/corpse restore will not work correctly.".color())
            clogger.warn("&c[AuthProxyWarning]&f Install nLogin/AuthMe on this backend server, or disable auth gate in config.yml.".color())
            return true
        }
        return false
    }

    fun tick() {
        val now = System.currentTimeMillis()
        val delayMillis = maxDeferMillis
        pending.entries.toList().forEach { entry ->
            val uuid = entry.key
            val authTime = entry.value
            val player = Bukkit.getPlayer(uuid) ?: run {
                clogger.debug("AuthGate.tick: player $uuid not online, clearing pending")
                clear(uuid)
                return@forEach
            }

            if (shouldDefer(player)) {
                // Player is still not authenticated
                if (authTime == 0L) {
                    // First time seeing this player deferred - record start time
                    pending[uuid] = now
                    clogger.debug("AuthGate.tick: player ${player.name} deferred (not authenticated), started defer timer")
                } else if (now - authTime >= delayMillis) {
                    // Deferred too long - force restore anyway
                    clogger.warn("AuthGate.tick: player ${player.name} deferred for too long (${delayMillis / 1000}s), forcing restore")
                    clear(uuid)
                    if (player.isOnline && player.isGhost()) {
                        plugin.ghostService.restoreGhostMode(player)
                        plugin.corpseService.restoreCorpse(player)
                    }
                }
                return@forEach
            }

            // Player is considered authenticated
            val startTime = if (authTime == 0L) now else authTime
            pending[uuid] = startTime

            // If auth was just detected (via event or tick), check if enough time has passed
            // for the login GUI to close, then restore immediately
            if (now - startTime >= 100L) { // small buffer to let GUI close
                clogger.debug("AuthGate.tick: player ${player.name} authenticated, restoring ghost/corpse")
                clear(uuid)
                if (player.isOnline && player.isGhost()) {
                    plugin.ghostService.restoreGhostMode(player)
                    plugin.corpseService.restoreCorpse(player)
                }
            }
        }
    }
}
