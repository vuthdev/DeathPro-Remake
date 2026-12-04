package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Comment

@ConfigSerializable
data class Messages(
    @Comment("Prefix shown in front of every plugin message. Supports & color codes.")
    val prefix: String = "&f[&c&lDEATHPRO&f] ",
    val ghost: GhostMessages = GhostMessages(),
)

@ConfigSerializable
data class GhostMessages(
    @Comment("Large title shown to a player the moment they die.")
    val title: String = "&cYou died!",
    @Comment("Line under the title, shown every second of the ghost countdown. {time} is replaced with the seconds left.")
    val subtitle: String = "&7Respawning in &f{time}s",
    @Comment("Shown when the player respawns normally after the ghost countdown ends.")
    val respawned: String = "&aYou have respawned!",
    @Comment("Sent when a dead player tries to break, place, or interact with something.")
    val cantInteract: String = "&cYou can't do that while dead.",
    @Comment("Sent when a dead player tries to use a command that is blocked for ghosts.")
    val cantCommand: String = "&cYou can't use commands while dead.",
)
