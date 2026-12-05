package org.firestorm.deathproRemake.integration.auth

import com.nickuc.login.api.nLoginAPI
import com.nickuc.login.api.types.Identity
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class NLoginHook : AuthHook {
    override val pluginName = "nLogin"
    // Track which players we've already logged the nLogin API error for,
    // to avoid flooding the console on every tick.
    private val alreadyLogged = ConcurrentHashMap.newKeySet<Player>()

    override fun isPresent(): Boolean =
        Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true

    override fun isAuthenticated(player: Player): Boolean {
        val api = nLoginAPI.getApi()
        if (!api.isAvailable) {
            org.firestorm.deathproRemake.DeathproRemake.instance.componentLogger
                .debug("nLogin API not available for player ${player.name}")
            return false
        }

        val identity = Identity.ofKnownName(player.name)
        return runCatching {
            val result = api.isAuthenticated(identity)
            org.firestorm.deathproRemake.DeathproRemake.instance.componentLogger
                .debug("nLogin isAuthenticated(${player.name}) = $result")
            result
        }.getOrElse { ex: Throwable ->
            if (alreadyLogged.add(player)) {
                org.firestorm.deathproRemake.DeathproRemake.instance.componentLogger
                    .warn("nLogin isAuthenticated(${player.name}) threw: ${ex.message ?: "unknown"}")
            }
            false
        }
    }
}
