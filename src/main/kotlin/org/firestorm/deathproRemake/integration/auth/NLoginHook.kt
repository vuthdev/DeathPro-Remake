package org.firestorm.deathproRemake.integration.auth

import org.bukkit.Bukkit
import org.bukkit.entity.Player

class NLoginHook : AuthHook {
    override val pluginName = "nLogin"

    override fun isPresent(): Boolean =
        Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true

    /**
     * nLogin uses events (AuthenticateEvent, SessionLoginEvent, PremiumLoginEvent)
     * to signal authentication completion, not isAuthenticated(). The API call
     * throws a deserialization error on proxy-backend setups. Return false here
     * so AuthGate defers until the event fires.
     */
    override fun isAuthenticated(player: Player): Boolean = false
}
