package org.firestorm.deathproRemake.integration.skins

import net.skinsrestorer.api.SkinsRestorerProvider
import net.skinsrestorer.api.VersionProvider
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.firestorm.deathproRemake.common.extension.clogger
import org.firestorm.deathproRemake.model.NpcSkinData

// Presence-gated like the auth hooks: resolves the player's SkinsRestorer-selected
// skin for corpse rendering. Without SR (or with an incompatible major API) the
// corpse falls back to the GameProfile texture, then the default skin.
class SkinsRestorerHook {
    private var present: Boolean? = null
    private var warned = false

    fun isPresent(): Boolean {
        present?.let { return it }

        val pluginEnabled = Bukkit.getPluginManager().getPlugin("SkinsRestorer")?.isEnabled == true
        if (!pluginEnabled) return false

        val resolved = runCatching {
            SkinsRestorerProvider.get()
            VersionProvider.isCompatibleWith("15")
        }.getOrDefault(false)
        present = resolved

        if (!resolved && !warned) {
            warned = true
            clogger.warn("SkinsRestorer found but its API is not compatible with major 15; corpse skins fall back to the player profile")
        }
        return resolved
    }

    fun skinFor(player: Player): NpcSkinData? {
        if (!isPresent()) return null

        return runCatching {
            SkinsRestorerProvider.get().skinStorage
                .getPlayerSkin(player.name, true)
                .map { NpcSkinData(it.skinProperty.value, it.skinProperty.signature) }
                .orElse(null)
        }.getOrNull()
    }
}
