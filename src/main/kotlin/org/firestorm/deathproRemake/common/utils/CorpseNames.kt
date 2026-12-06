package org.firestorm.deathproRemake.common.utils

// Scoreboard teams match entries by name, so a corpse named after its owner would
// hide the owner's real name tag too. The underscore keeps it from being a valid
// premium username, and the profile name and team entry must share this one source.
object CorpseNames {
    fun forEntity(entityId: Int): String = "npc_$entityId"
}
