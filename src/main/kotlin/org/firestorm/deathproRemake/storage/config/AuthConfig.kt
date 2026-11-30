package org.firestorm.deathproRemake.storage.config

import org.bukkit.configuration.file.FileConfiguration

class AuthConfig(config: FileConfiguration) : ConfigSection(config, "auth") {
    val enabled get() = boolean("enabled", true)
}
