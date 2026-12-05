package org.firestorm.deathproRemake.eventlistener

import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.player.PlayerJoinEvent
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.base.BaseListener
import org.firestorm.deathproRemake.common.constants.BaseConstants
import org.firestorm.deathproRemake.common.extension.color
import org.firestorm.deathproRemake.common.extension.isGhost

class OnJoinListener(private val p: DeathproRemake): BaseListener(p) {

    @EventHandler
    fun onJoin(e: PlayerJoinEvent) {
        val player = e.player

        if (config.updateChecker.notifyOps && config.updateChecker.enabled) {
            p.updateChecker.notifyPlayer(player)
        }

        // Warn OPs if auth gate is enabled but no local auth plugin is present
        // (e.g., nLogin/AuthMe running on proxy instead of this backend server)
        if (player.hasPermission(BaseConstants.ADMIN_PERMISSION) && p.authGate.isAuthMisconfigured()) {
            scheduler.runTaskLater(plugin, Runnable {
                if (!player.isOnline) return@Runnable
                player.sendMessage(
                    "${p.messageConfig.rawPrefix()}&c[AuthProxyWarning]&f Auth gate is enabled but no local auth plugin found (nLogin/AuthMe).".color()
                )
                player.sendMessage(
                    "&c[AuthProxyWarning]&7 If nLogin/AuthMe is on a proxy (Velocity/Bungee), ghost/corpse restore will not work.".color()
                )
                player.sendMessage(
                    "&c[AuthProxyWarning]&7 Install nLogin/AuthMe on this backend server, or disable auth gate in config.yml.".color()
                )
            }, 20L)
        }

        scheduler.runTaskLater(plugin, Runnable {
            if (!player.isOnline) return@Runnable

            if (!player.isGhost()) return@Runnable

            if (p.authGate.shouldDefer(player)) {
                p.authGate.markPending(player.uniqueId)
                return@Runnable
            }

            p.corpseService.restoreCorpse(player)
            p.ghostService.restoreGhostMode(player)
        }, 10L)
    }
}