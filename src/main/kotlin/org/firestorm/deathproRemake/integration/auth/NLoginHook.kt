package org.firestorm.deathproRemake.integration.auth

import com.nickuc.login.api.nLoginAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player

class NLoginHook : AuthHook {
    override val pluginName = "nLogin"

    override fun isPresent(): Boolean =
        Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true

    override fun isAuthenticated(player: Player): Boolean {
        val api = nLoginAPI.getApi()
        return api.isAvailable && api.isAuthenticated(player.name)
    }
}
