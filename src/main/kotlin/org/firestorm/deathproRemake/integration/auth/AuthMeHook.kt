package org.firestorm.deathproRemake.integration.auth

import fr.xephi.authme.api.v3.AuthMeApi
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin

class AuthMeHook(private val plugin: JavaPlugin) : AuthHook {
    override val pluginName = "AuthMe"

    override fun isPresent(): Boolean =
        Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true

    override fun isAuthenticated(player: Player): Boolean =
        runCatching { AuthMeApi.getInstance()?.isAuthenticated(player) ?: false }.getOrDefault(false)
}
