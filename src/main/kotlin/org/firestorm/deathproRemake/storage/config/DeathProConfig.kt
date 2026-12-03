package org.firestorm.deathproRemake.storage.config

import org.firestorm.deathproRemake.DeathproRemake
import org.spongepowered.configurate.CommentedConfigurationNode
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.io.File

class DeathProConfig(private val plugin: DeathproRemake) {

    private val settingsLoader = loader(
        "config.yml",
        "DeathPro Remake settings. Missing keys are added automatically.",
    )
    private val messagesLoader = loader(
        "messages.yml",
        "DeathPro Remake messages. Missing keys are added automatically.",
    )

    @Volatile var auth: Auth = Auth()
        private set
    @Volatile var ghost: Ghost = Ghost()
        private set
    @Volatile var corpse: Corpse = Corpse()
        private set
    @Volatile var updateChecker: UpdateChecker = UpdateChecker()
        private set
    @Volatile var messages: Messages = Messages()
        private set

    init {
        reload()
    }

    fun reload() {
        loadSettings()
        loadMessages()
    }

    private fun loadSettings() {
        val failures = mutableListOf<String>()
        val root = root(settingsLoader, "config.yml") ?: return

        readSection(root, "auth", Auth::class.java, "config.yml", failures)?.let { auth = it }
        readSection(root, "ghost", Ghost::class.java, "config.yml", failures)?.let { loaded ->
            val fixed = loaded.sanitized()
            if (fixed != loaded) {
                plugin.logger.warning("config.yml: ghost.duration must be >= 0, got ${loaded.duration}; clamped to ${fixed.duration}")
            }
            ghost = fixed
        }
        readSection(root, "corpse", Corpse::class.java, "config.yml", failures)?.let { loaded ->
            val fixed = loaded.sanitized()
            if (fixed != loaded) {
                plugin.logger.warning("config.yml: corpse.duration must be >= 0, got ${loaded.duration}; clamped to ${fixed.duration}")
            }
            corpse = fixed
        }
        readSection(root, "update-checker", UpdateChecker::class.java, "config.yml", failures)?.let { updateChecker = it }

        if (failures.isEmpty()) {
            root.node("auth").set(Auth::class.java, auth)
            root.node("ghost").set(Ghost::class.java, ghost)
            root.node("corpse").set(Corpse::class.java, corpse)
            root.node("update-checker").set(UpdateChecker::class.java, updateChecker)
            save(settingsLoader, "config.yml", root)
        }
    }

    private fun loadMessages() {
        val failures = mutableListOf<String>()
        val root = root(messagesLoader, "messages.yml") ?: return

        readScalar(root, "prefix", "messages.yml", failures)?.let { messages = messages.copy(prefix = it) }
        readSection(root, "ghost", GhostMessages::class.java, "messages.yml", failures)?.let { messages = messages.copy(ghost = it) }

        if (failures.isEmpty()) {
            root.node("prefix").set(String::class.java, messages.prefix)
            root.node("ghost").set(GhostMessages::class.java, messages.ghost)
            save(messagesLoader, "messages.yml", root)
        }
    }

    private fun loader(fileName: String, header: String): YamlConfigurationLoader =
        YamlConfigurationLoader.builder()
            .path(File(plugin.dataFolder, fileName).toPath())
            .nodeStyle(NodeStyle.BLOCK)
            .defaultOptions { options ->
                options.header(header).serializers { builder ->
                    builder.registerAnnotatedObjects(objectMapperFactory())
                }
            }
            .build()

    private fun root(loader: YamlConfigurationLoader, fileName: String): CommentedConfigurationNode? =
        try {
            loader.load()
        } catch (e: Exception) {
            plugin.logger.severe("$fileName could not be parsed, using defaults: ${e.message}")
            null
        }

    private fun <T : Any> readSection(
        root: ConfigurationNode,
        key: String,
        type: Class<T>,
        fileName: String,
        failures: MutableList<String>,
    ): T? =
        runCatching { root.node(key).get(type) }
            .getOrElse { e ->
                plugin.logger.warning("$fileName: could not read '$key': ${e.message}; keeping previous value")
                failures += key
                null
            }

    private fun readScalar(
        root: ConfigurationNode,
        key: String,
        fileName: String,
        failures: MutableList<String>,
    ): String? =
        runCatching { root.node(key).get(String::class.java) }
            .getOrElse { e ->
                plugin.logger.warning("$fileName: could not read '$key': ${e.message}; keeping previous value")
                failures += key
                null
            }

    private fun save(loader: YamlConfigurationLoader, fileName: String, root: CommentedConfigurationNode) {
        try {
            loader.save(root)
            // Configurate's YAML dumper drops node comments (dumps raw values only),
            // so the @Comment documentation is re-inserted at text level. Inserting
            // '#' lines cannot invalidate the YAML, and a comment already present
            // directly above a key is left alone (commentIfAbsent semantics).
            writeComments(fileName, root)
        } catch (e: Exception) {
            plugin.logger.warning("could not save $fileName: ${e.message}")
        }
    }

    private fun writeComments(fileName: String, root: CommentedConfigurationNode) {
        val comments = LinkedHashMap<List<String>, String>()
        collectComments(root, emptyList(), comments)
        if (comments.isEmpty()) return

        val file = File(plugin.dataFolder, fileName)
        val out = mutableListOf<String>()
        val stack = ArrayDeque<Pair<Int, String>>()
        for (line in file.readLines()) {
            val match = KEY_LINE.matchEntire(line)
            if (match != null) {
                val indent = match.groupValues[1].length
                while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeLast()
                stack.addLast(indent to match.groupValues[2])

                val comment = comments[stack.map { it.second }]
                if (comment != null && out.lastOrNull()?.startsWith("${match.groupValues[1]}#") != true) {
                    out += "${match.groupValues[1]}# $comment"
                }
            }
            out += line
        }
        file.writeText(out.joinToString("\n") + "\n")
    }

    private fun collectComments(node: CommentedConfigurationNode, path: List<String>, into: MutableMap<List<String>, String>) {
        node.comment()?.let { if (path.isNotEmpty()) into[path] = it }
        for ((key, child) in node.childrenMap()) {
            collectComments(child, path + key.toString(), into)
        }
    }

    private companion object {
        val KEY_LINE = Regex("(\\s*)([A-Za-z0-9_-]+):.*")
    }
}
