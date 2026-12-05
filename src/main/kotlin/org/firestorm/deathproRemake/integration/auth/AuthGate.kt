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
    // pending: UUID -> timestamp (millis) when the player joined and was deferred.
    // Used only as a safety-net timeout if the auth event never fires.
    private val pending = ConcurrentHashMap<UUID, Long>()

    // Safety-net: force restore if pending for longer than this (millis).
    // nLogin events should handle restoration immediately, so this is only
    // for edge cases where an event is missed.
    private val maxDeferMillis = 30_000L

    fun isEnabled(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.any { it.isPresent() }

    /**
     * Returns true if the player should be deferred (not yet authenticated).
     * For nLogin: always defers until an auth event fires (onAuthenticated).
     * For AuthMe: defers until isAuthenticated() returns true.
     */
    fun shouldDefer(player: Player): Boolean =
        isEnabled() && hooks.none { it.isPresent() && isAuthenticated(it, player) }

    private fun isAuthenticated(hook: AuthHook, player: Player): Boolean =
        runCatching { hook.isAuthenticated(player) }.getOrDefault(false)

    fun markPending(uuid: UUID) {
        pending[uuid] = System.currentTimeMillis()
    }

    fun clear(uuid: UUID) {
        pending.remove(uuid)
    }

    fun isPending(uuid: UUID): Boolean = pending.containsKey(uuid)

    fun clearAll() {
        pending.clear()
    }

    /** Called by the nLogin authentication event listener. Restores ghost mode and corpse immediately. */
    fun onAuthenticated(player: Player) {
        val uuid = player.uniqueId
        if (!isPending(uuid)) return

        clogger.debug("AuthGate.onAuthenticated(${player.name}) - restoring ghost/corpse immediately")
        clear(uuid)
        if (player.isOnline && player.isGhost()) {
            plugin.ghostService.restoreGhostMode(player)
            plugin.corpseService.restoreCorpse(player)
        }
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
        pending.entries.toList().forEach { entry ->
            val uuid = entry.key
            val joinTime = entry.value
            val player = Bukkit.getPlayer(uuid) ?: run {
                clogger.debug("AuthGate.tick: player $uuid not online, clearing pending")
                clear(uuid)
                return@forEach
            }

            if (shouldDefer(player)) {
                // Still waiting for authentication event.
                // Safety net: force restore if deferred too long.
                if (now - joinTime >= maxDeferMillis) {
                    clogger.warn("AuthGate.tick: player ${player.name} deferred for too long (${maxDeferMillis / 1000}s), forcing restore as safety net")
                    clear(uuid)
                    if (player.isOnline && player.isGhost()) {
                        plugin.ghostService.restoreGhostMode(player)
                        plugin.corpseService.restoreCorpse(player)
                    }
                }
                return@forEach
            }

            // Player is authenticated (AuthMe case). Restore immediately.
            clogger.debug("AuthGate.tick: player ${player.name} authenticated via tick, restoring ghost/corpse")
            clear(uuid)
            if (player.isOnline && player.isGhost()) {
                plugin.ghostService.restoreGhostMode(player)
                plugin.corpseService.restoreCorpse(player)
            }
        }
    }
}
