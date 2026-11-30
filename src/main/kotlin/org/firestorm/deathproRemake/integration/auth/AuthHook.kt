package org.firestorm.deathproRemake.integration.auth

import org.bukkit.entity.Player

interface AuthHook {
    val pluginName: String

    fun isPresent(): Boolean

    fun isAuthenticated(player: Player): Boolean
}
