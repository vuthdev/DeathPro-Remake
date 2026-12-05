package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Comment

@ConfigSerializable
data class Settings(
    @Comment("Authentication gate before ghost and corpse restore.")
    val auth: Auth = Auth(),
    @Comment("Ghost mode settings.")
    val ghost: Ghost = Ghost(),
    @Comment("Corpse settings.")
    val corpse: Corpse = Corpse(),
    @Comment("Update checker settings.")
    val updateChecker: UpdateChecker = UpdateChecker(),
)

@ConfigSerializable
data class Auth(
    @Comment("Wait for players to log in via AuthMe or nLogin before their ghost body and corpse appear.")
    val enabled: Boolean = true,
    @Comment("Seconds to wait after authentication before restoring ghost mode and corpse. Gives login plugins time to close their GUI.")
    val delaySeconds: Int = 3,
)

@ConfigSerializable
data class Ghost(
    @Comment("How long a player stays in ghost mode after dying, in seconds. 0 respawns them instantly.")
    val duration: Long = 10,
    @Comment("Whether dead players may still use the chat while in ghost mode.")
    val allowChat: Boolean = true,
) {
    fun sanitized() = copy(duration = duration.coerceAtLeast(0))
}

@ConfigSerializable
data class Corpse(
    @Comment("How long a player's corpse stays at their death spot, in seconds.")
    val duration: Long = 10,
    @Comment("Pose of the corpse model. Allowed values: SLEEPING or SWIMMING.")
    val pose: CorpsePose = CorpsePose.SLEEPING,
) {
    fun sanitized() = copy(duration = duration.coerceAtLeast(0))
}

enum class CorpsePose { SLEEPING, SWIMMING }

@ConfigSerializable
data class UpdateChecker(
    @Comment("Check this plugin's GitHub releases for a newer version on startup.")
    val enabled: Boolean = true,
    @Comment("Show update notifications in game to online operators.")
    val notifyOps: Boolean = true,
)
