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
    @Comment("Defer ghost restore until the player logs in.")
    val enabled: Boolean = true,
)

@ConfigSerializable
data class Ghost(
    @Comment("How long the ghost countdown lasts, in seconds.")
    val duration: Long = 10,
    @Comment("Allow dead players to chat.")
    val allowChat: Boolean = true,
) {
    fun sanitized() = copy(duration = duration.coerceAtLeast(0))
}

@ConfigSerializable
data class Corpse(
    @Comment("How long a corpse stays, in seconds.")
    val duration: Long = 10,
    @Comment("Allowed values: SLEEPING, SWIMMING")
    val pose: CorpsePose = CorpsePose.SLEEPING,
) {
    fun sanitized() = copy(duration = duration.coerceAtLeast(0))
}

enum class CorpsePose { SLEEPING, SWIMMING }

@ConfigSerializable
data class UpdateChecker(
    @Comment("Check GitHub for a newer release on startup.")
    val enabled: Boolean = true,
    @Comment("Notify operators in game when an update is available.")
    val notifyOps: Boolean = true,
)
