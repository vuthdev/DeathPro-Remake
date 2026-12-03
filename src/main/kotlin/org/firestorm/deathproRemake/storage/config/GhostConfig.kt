package org.firestorm.deathproRemake.storage.config

import org.bukkit.configuration.file.FileConfiguration

class GhostConfig(config: FileConfiguration) : ConfigSection(config, "ghost") {
    val duration get() = long("duration", 10)
    val allowChat get() = boolean("allow-chat", true)
}