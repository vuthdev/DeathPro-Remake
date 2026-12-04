package org.firestorm.deathproRemake.storage.config

import java.io.File

// Build-time only (generateDefaultConfig task): writes fresh default config.yml
// and messages.yml from the data classes so the plugin jar ships them.
fun main(args: Array<String>) {
    val dir = File(args.firstOrNull() ?: error("usage: <output-dir>")).apply { mkdirs() }
    ConfigFiles.writeSettingsDefaults(dir.toPath())
    ConfigFiles.writeMessagesDefaults(dir.toPath())
}
