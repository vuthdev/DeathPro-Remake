package org.firestorm.deathproRemake.integration.auth

import com.nickuc.login.api.nLoginAPI
import com.nickuc.login.api.types.Identity
import org.bukkit.Bukkit
import org.bukkit.entity.Player

class NLoginHook : AuthHook {
    override val pluginName = "nLogin"

    override fun isPresent(): Boolean =
        Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true

    override fun isAuthenticated(player: Player): Boolean {
        val api = nLoginAPI.getApi()
        if (!api.isAvailable) return false

        val identity = Identity.ofKnownName(player.name)
        return runCatching {
            // nLogin Premium may report a player as authenticated (premium account
            // or active login session) while the password GUI is still showing.
            // If there is still time remaining to authenticate, treat the player
            // as not yet authenticated so DeathPro defers ghost/corpse restore.
            val remaining = api.getRemainingSeconds(identity)
            if (remaining > 0L) return@runCatching false
            api.isAuthenticated(identity)
        }.getOrElse { _ ->
            // Fallback if getRemainingSeconds is not available in this nLogin version
            api.isAuthenticated(identity)
        }
    }
}
