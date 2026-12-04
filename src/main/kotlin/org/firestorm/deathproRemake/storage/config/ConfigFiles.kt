package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Path

// Bukkit-free: shared Configurate plumbing for the runtime loader and the
// build-time default-config generator. Single definition of file names,
// headers, and loader options.
internal object ConfigFiles {
    const val SETTINGS_FILE = "config.yml"
    const val MESSAGES_FILE = "messages.yml"

    private const val SETTINGS_HEADER = "DeathPro Remake settings. Missing keys are added automatically."
    private const val MESSAGES_HEADER = "DeathPro Remake messages. Missing keys are added automatically."

    fun settingsLoader(dir: Path): YamlConfigurationLoader = loader(dir.resolve(SETTINGS_FILE), SETTINGS_HEADER)

    fun messagesLoader(dir: Path): YamlConfigurationLoader = loader(dir.resolve(MESSAGES_FILE), MESSAGES_HEADER)

    // Writes fresh default values section-by-section, identical to the runtime
    // write-backs, so the bundled template matches what a server generates.
    fun writeSettingsDefaults(dir: Path) {
        val loader = settingsLoader(dir)
        val root = loader.load()
        root.node("auth").set(Auth::class.java, Auth())
        root.node("ghost").set(Ghost::class.java, Ghost())
        root.node("corpse").set(Corpse::class.java, Corpse())
        root.node("update-checker").set(UpdateChecker::class.java, UpdateChecker())
        loader.save(root)
    }

    fun writeMessagesDefaults(dir: Path) {
        val loader = messagesLoader(dir)
        val root = loader.load()
        root.node("prefix").set(String::class.java, Messages().prefix)
        root.node("ghost").set(GhostMessages::class.java, Messages().ghost)
        loader.save(root)
    }

    private fun loader(file: Path, header: String): YamlConfigurationLoader =
        YamlConfigurationLoader.builder()
            .path(file)
            .nodeStyle(NodeStyle.BLOCK)
            .defaultOptions { options ->
                options.header(header).serializers { builder ->
                    builder.registerAnnotatedObjects(objectMapperFactory())
                }
            }
            .build()
}
