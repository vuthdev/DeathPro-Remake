package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Comment

@ConfigSerializable
data class Messages(
    @Comment("Chat prefix, added to prefixed messages.")
    val prefix: String = "&f[&c&lDEATHPRO&f] ",
    val ghost: GhostMessages = GhostMessages(),
)

@ConfigSerializable
data class GhostMessages(
    @Comment("Big title shown on death.")
    val title: String = "&cYou died!",
    @Comment("Subtitle shown on death. {time} is the remaining seconds.")
    val subtitle: String = "&7Respawning in &f{time}s",
    @Comment("Shown when the ghost respawns.")
    val respawned: String = "&aYou have respawned!",
    @Comment("Shown when a ghost tries to interact.")
    val cantInteract: String = "&cYou can't do that while dead.",
    @Comment("Shown when a ghost tries to use a blocked command.")
    val cantCommand: String = "&cYou can't use commands while dead.",
)
