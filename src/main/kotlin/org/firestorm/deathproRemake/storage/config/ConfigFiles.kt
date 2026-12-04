package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.CommentedConfigurationNode
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.io.File
import java.nio.file.Path

// Bukkit-free: shared Configurate plumbing for the runtime loader and the
// build-time default-config generator. Single definition of file names,
// headers, loader options, and comment injection.
internal object ConfigFiles {
    const val SETTINGS_FILE = "config.yml"
    const val MESSAGES_FILE = "messages.yml"

    private const val SETTINGS_HEADER = "DeathPro Remake settings. Missing keys are added automatically."
    private const val MESSAGES_HEADER = "DeathPro Remake messages. Missing keys are added automatically."

    fun settingsLoader(dir: Path): YamlConfigurationLoader = loader(dir.resolve(SETTINGS_FILE), SETTINGS_HEADER)

    fun messagesLoader(dir: Path): YamlConfigurationLoader = loader(dir.resolve(MESSAGES_FILE), MESSAGES_HEADER)

    // Mirrors DeathProConfig's first-boot flow exactly: read phase, write phase,
    // save, then the same comment injection a real server produces. The file is
    // deleted first so stray keys can never survive into the bundled template.
    fun writeSettingsDefaults(dir: Path) {
        val file = dir.resolve(SETTINGS_FILE).toFile()
        file.delete()
        val loader = settingsLoader(dir)
        val root = loader.load()
        root.node("auth").get(Auth::class.java)
        root.node("ghost").get(Ghost::class.java)
        root.node("corpse").get(Corpse::class.java)
        root.node("update-checker").get(UpdateChecker::class.java)
        root.node("auth").set(Auth::class.java, Auth())
        root.node("ghost").set(Ghost::class.java, Ghost())
        root.node("corpse").set(Corpse::class.java, Corpse())
        root.node("update-checker").set(UpdateChecker::class.java, UpdateChecker())
        loader.save(root)
        writeComments(file, root, emptyMap())
    }

    fun writeMessagesDefaults(dir: Path) {
        val file = dir.resolve(MESSAGES_FILE).toFile()
        file.delete()
        val loader = messagesLoader(dir)
        val root = loader.load()
        root.node("prefix").get(String::class.java)
        root.node("ghost").get(GhostMessages::class.java)
        root.node("prefix").set(String::class.java, Messages().prefix)
        root.node("ghost").set(GhostMessages::class.java, Messages().ghost)
        loader.save(root)
        writeComments(file, root, emptyMap())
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

    fun saveWithComments(file: File, loader: YamlConfigurationLoader, root: CommentedConfigurationNode) {
        val userComments = readFileComments(file)
        loader.save(root)
        writeComments(file, root, userComments)
    }

    private fun writeComments(file: File, root: CommentedConfigurationNode, userComments: Map<List<String>, List<String>>) {
        val pluginComments = LinkedHashMap<List<String>, String>()
        collectComments(root, emptyList(), pluginComments)
        if (pluginComments.isEmpty() && userComments.isEmpty()) return

        val out = mutableListOf<String>()
        val stack = ArrayDeque<Pair<Int, String>>()
        for (line in file.readLines()) {
            val match = KEY_LINE.matchEntire(line)
            if (match != null) {
                val indent = match.groupValues[1].length
                while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeLast()
                stack.addLast(indent to match.groupValues[2])

                val path = stack.map { it.second }
                val above = out.lastOrNull()?.startsWith("${match.groupValues[1]}#") == true
                if (!above) {
                    val userLines = userComments[path]
                    if (userLines != null) {
                        userLines.forEach { out += "${match.groupValues[1]}# $it" }
                    } else {
                        pluginComments[path]?.let { out += "${match.groupValues[1]}# $it" }
                    }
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

    private fun readFileComments(file: File): Map<List<String>, List<String>> {
        if (!file.exists()) return emptyMap()

        val result = LinkedHashMap<List<String>, List<String>>()
        val pending = mutableListOf<String>()
        val stack = ArrayDeque<Pair<Int, String>>()
        var seenKey = false
        for (raw in file.readLines()) {
            val match = KEY_LINE.matchEntire(raw)
            when {
                match != null -> {
                    val indent = match.groupValues[1].length
                    while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeLast()
                    stack.addLast(indent to match.groupValues[2])
                    if (seenKey && pending.isNotEmpty()) {
                        result[stack.map { it.second }] = pending.map { it.trim().removePrefix("#").trim() }
                    }
                    pending.clear()
                    seenKey = true
                }
                raw.trimStart().startsWith("#") -> pending += raw
                else -> pending.clear() // blank lines and non-key structure lines break contiguity
            }
        }
        return result
    }

    // Matches simple block-mapping key lines only (no quoted keys, no list items).
    private val KEY_LINE = Regex("(\\s*)([A-Za-z0-9_-]+):.*")
}
