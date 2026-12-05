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
    private val pending = ConcurrentHashMap.newKeySet<UUID>()

    fun isEnabled(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.any { it.isPresent() }

    /**
     * Checks if auth is enabled in config but no local auth plugin (nLogin/AuthMe)
     * is present on this server. This happens when DeathPro runs on a backend
     * Paper server but the auth plugin is on a proxy (Velocity/Bungee).
     * Logs a console warning and returns true if OPs should be warned.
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

    /** Returns true if auth is enabled but no local auth plugin is present (misconfigured proxy setup). */
    fun isAuthMisconfigured(): Boolean =
        plugin.deathProConfig.auth.enabled && hooks.none { it.isPresent() }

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

    /** Called by the nLogin authentication event listener when a player finishes authenticating. Restores ghost mode and corpse immediately. */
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
