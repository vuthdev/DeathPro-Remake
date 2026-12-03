package org.firestorm.deathproRemake.storage.config

import net.kyori.adventure.text.Component
import org.firestorm.deathproRemake.common.extension.formatColor

class MessageConfig(private val config: DeathProConfig) {

    private val messages get() = config.messages

    val ghostTitle get() = bare(messages.ghost.title)
    val ghostRespawned get() = bare(messages.ghost.respawned)
    val ghostCantInteract get() = prefixed(messages.ghost.cantInteract)
    val ghostCantCommand get() = prefixed(messages.ghost.cantCommand)

    fun ghostSubtitle(time: Int) = bare(messages.ghost.subtitle, "time" to time)

    fun rawPrefix(): String = messages.prefix

    private fun bare(text: String, vararg placeholders: Pair<String, Any>): Component =
        text.formatColor(*placeholders)

    private fun prefixed(text: String, vararg placeholders: Pair<String, Any>): Component =
        (messages.prefix + text).formatColor(*placeholders)
}
