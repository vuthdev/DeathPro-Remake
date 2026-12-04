# Config Refactor (Configurate) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the hand-written Bukkit YAML wrappers and string-keyed message constants with typed Kotlin data classes loaded through Configurate, so defaults, comments, and structure live in code and the YAML files maintain themselves.

**Architecture:** Two Configurate `YamlConfigurationLoader`s (one for `config.yml`, one for `messages.yml`) deserialize per-section into immutable `@ConfigSerializable` data classes. `DeathProConfig` becomes the manager holding `@Volatile` section state with keep-last-known-good failure semantics; `MessageConfig` becomes a formatting facade over `config.messages`. All transitive classes are shaded and relocated.

**Tech Stack:** Kotlin 2.4.0, Paper 1.21.1, Java 21, Shadow 9.4.2, Configurate 4.2.0 (`configurate-yaml`, `configurate-extra-kotlin`).

**Spec:** `docs/superpowers/specs/2026-12-03-config-refactor-design.md` (approved). The plan argues from the spec; executors read both.

## Global Constraints

- Dependencies, exact: `org.spongepowered:configurate-yaml:4.2.0` and `org.spongepowered:configurate-extra-kotlin:4.2.0`.
- Exclude `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm` from `configurate-extra-kotlin`.
- Shadow relocations, exact: `org.spongepowered.configurate` -> `org.firestorm.deathproRemake.libs.configurate`; `io.leangen.geantyref` -> `org.firestorm.deathproRemake.libs.geantyref`.
- Configurate maps camelCase fields to kebab-case YAML keys; existing `config.yml` / `messages.yml` keys must stay valid.
- No gameplay behavior change. `ghost.duration` and `corpse.duration` stay `Long` seconds, default `10`; sanitized with `coerceAtLeast(0)`.
- Enum parsing is case-insensitive via Configurate's default `EnumValueSerializer`; no custom serializer.
- Whole-file parse failure: severe log, boot with defaults, never overwrite the file.
- Section failure on first boot: defaults; on `/deathpro reload`: keep last-known-good. Either way, skip saving that file.
- Clean load: write sections back and save (file reformats once, then is byte-stable).
- `MessageConfig` keeps its used public API so its five consumer files need zero changes; drop the unused `bareOrDefault` and no-arg `ghostSubtitle`.
- Keep `version=1.2.6` and the existing commit style (`feat:`, `build:`, `fix:`).

## Precondition (user gate)

The working tree currently holds uncommitted approved work (13 modified files plus the staged removal of `build/`, `.gradle/`, `.idea/`). Commit it before Task 1, or no later than Task 1's commit step. Get the user's OK on the commit (they commit manually by preference).

## Review Focus

Inputs the spec implies that no automated test covers (this repo has no test harness; verification is build + local Paper run). Each is pinned by a verification step in Task 5.

1. Both config files missing on a clean server -> both created with defaults and `@Comment` comments.
2. An existing 1.2.6 config -> values and user comments survive; file reformats once, then is byte-stable across restarts.
3. `corpse.pose: typo` -> warning logged, section falls back to `SLEEPING`, file not rewritten.
4. Corrupt YAML syntax in `config.yml` -> severe log, plugin still starts with defaults, file not rewritten.
5. `/deathpro reload` with one broken section -> other sections pick up edits, the broken one keeps last-known-good.

---

### Task 1: Dependencies and shadow relocations

**Files:**
- Modify: `build.gradle.kts` (dependencies block, and the `shadowJar { ... }` block inside `tasks { }`)

**Interfaces:**
- Consumes: nothing.
- Produces: shaded, relocated Configurate on the runtime classpath for Tasks 3 and 4. No code uses it yet.

- [ ] **Step 1: Add the dependencies**

In `dependencies { }` next to the other `implementation` entries:

```kotlin
implementation("org.spongepowered:configurate-yaml:4.2.0")
implementation("org.spongepowered:configurate-extra-kotlin:4.2.0") {
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
}
```

- [ ] **Step 2: Add the relocations**

In the existing `shadowJar { }` block, after the last `relocate(...)` call:

```kotlin
relocate("org.spongepowered.configurate", "org.firestorm.deathproRemake.libs.configurate")
relocate("io.leangen.geantyref", "org.firestorm.deathproRemake.libs.geantyref")
```

- [ ] **Step 3: Build and verify shading**

Run: `./gradlew build --no-daemon`
Expected: BUILD SUCCESSFUL.

Then verify in the jar:

```bash
echo "configurate=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'libs/configurate')"
echo "geantyref=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'libs/geantyref')"
echo "unrelocated=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'org/spongepowered' || true)"
echo "coroutines=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'kotlinx/coroutines' || true)"
```

Expected: `configurate` > 0, `geantyref` > 0, `unrelocated` = 0, `coroutines` = 0.

- [ ] **Step 4: Commit**

```bash
git add build.gradle.kts
git commit -m "build: add configurate dependencies and shadow relocations"
```

### Task 2: Typed settings and messages data classes

**Files:**
- Create: `src/main/kotlin/org/firestorm/deathproRemake/storage/config/Settings.kt`
- Create: `src/main/kotlin/org/firestorm/deathproRemake/storage/config/Messages.kt`

**Interfaces:**
- Consumes: shaded Configurate annotations from Task 1 (package stays `org.spongepowered.configurate...` in source; relocation happens at package time).
- Produces, consumed by Task 3: `Settings`, `Auth(enabled: Boolean)`, `Ghost(duration: Long, allowChat: Boolean)` with `sanitized(): Ghost`, `Corpse(duration: Long, pose: CorpsePose)` with `sanitized(): Corpse`, `enum class CorpsePose { SLEEPING, SWIMMING }`, `UpdateChecker(enabled: Boolean, notifyOps: Boolean)`, `Messages(prefix: String, ghost: GhostMessages)`, `GhostMessages(title, subtitle, respawned, cantInteract, cantCommand: String)`.

- [ ] **Step 1: Write `Settings.kt` exactly as spec section "Model"**

```kotlin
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
```

- [ ] **Step 2: Write `Messages.kt` exactly as spec section "Model"**

```kotlin
package org.firestorm.deathproRemake.storage.config

import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Comment

@ConfigSerializable
data class Messages(
    @Comment("Chat prefix, added to prefixed messages.")
    val prefix: String = "&f[&c&lDEATHPRO&f] ",
    val ghost: GhostMessages = GhostMessages(),
)

@ConfigSerializable
data class GhostMessages(
    @Comment("Big title shown on death.")
    val title: String = "&cYou died!",
    @Comment("Subtitle shown on death. {time} is the remaining seconds.")
    val subtitle: String = "&7Respawning in &f{time}s",
    @Comment("Shown when the ghost respawns.")
    val respawned: String = "&aYou have respawned!",
    @Comment("Shown when a ghost tries to interact.")
    val cantInteract: String = "&cYou can't do that while dead.",
    @Comment("Shown when a ghost tries to use a blocked command.")
    val cantCommand: String = "&cYou can't use commands while dead.",
)
```

- [ ] **Step 3: Build**

Run: `./gradlew build --no-daemon`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add src/main/kotlin/org/firestorm/deathproRemake/storage/config/Settings.kt src/main/kotlin/org/firestorm/deathproRemake/storage/config/Messages.kt
git commit -m "feat: add typed settings and messages data classes"
```

### Task 3: Configurate loader for `config.yml` and cutover

**Files:**
- Modify (full rewrite): `src/main/kotlin/org/firestorm/deathproRemake/storage/config/DeathProConfig.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/integration/auth/AuthGate.kt` (line 15)
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnJoinListener.kt` (line 17)
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/DeathproRemake.kt` (lines 70, 125-129)
- Delete: `storage/config/ConfigSection.kt`, `storage/config/AuthConfig.kt`, `storage/config/GhostConfig.kt`, `storage/config/CorpseConfig.kt`, `storage/config/UpdateCheckerConfig.kt`, `src/main/resources/config.yml`

`MessageConfig` stays untouched in this task (it still works off `messages.yml` on its own), so `MessageConstants.kt` and `src/main/resources/messages.yml` survive until Task 4.

**Interfaces:**
- Consumes: `Settings.kt` / `Messages.kt` types from Task 2.
- Produces, consumed by Task 4: `DeathProConfig` with `val auth: Auth`, `val ghost: Ghost`, `val corpse: Corpse`, `val updateChecker: UpdateChecker`, `val messages: Messages` (all `@Volatile`, `private set`), and `fun reload()`.

- [ ] **Step 1: Rewrite `DeathProConfig.kt`**

```kotlin
package org.firestorm.deathproRemake.storage.config

import org.firestorm.deathproRemake.DeathproRemake
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.kotlin.objectMapperFactory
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
            .header(header)
            .defaultOptions { options ->
                options.serializers { builder ->
                    builder.registerAnnotatedObjects(objectMapperFactory())
                }
            }
            .build()

    private fun root(loader: YamlConfigurationLoader, fileName: String): ConfigurationNode? =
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

    private fun save(loader: YamlConfigurationLoader, fileName: String, root: ConfigurationNode) {
        try {
            loader.save(root)
        } catch (e: Exception) {
            plugin.logger.warning("could not save $fileName: ${e.message}")
        }
    }
}
```

Note on `readSection` returning `T?`: Configurate returns a default instance for a missing section (implicit initialization) but the null-safe assignment handles both that and a thrown `SerializationException`, so a missing section can never crash the load. On reload, a failed section keeps its previous value because assignment only happens on success.

- [ ] **Step 2: Update the two renamed-property call sites**

`AuthGate.kt` line 15:
```kotlin
plugin.deathProConfig.auth.enabled && hooks.any { it.isPresent() }
```

`OnJoinListener.kt` line 17:
```kotlin
if (config.updateChecker.notifyOps && config.updateChecker.enabled) {
```

- [ ] **Step 3: Update `DeathproRemake.kt`**

Delete line 70 (`saveDefaultConfig()` in `onEnable`). In `loadConfig()`, delete the `saveDefaultConfig()` line so the body is only the two assignments (leave `messageConfig = MessageConfig(this)` for Task 4).

- [ ] **Step 4: Delete the dead wrapper classes and the resource**

```bash
git rm src/main/kotlin/org/firestorm/deathproRemake/storage/config/ConfigSection.kt src/main/kotlin/org/firestorm/deathproRemake/storage/config/AuthConfig.kt src/main/kotlin/org/firestorm/deathproRemake/storage/config/GhostConfig.kt src/main/kotlin/org/firestorm/deathproRemake/storage/config/CorpseConfig.kt src/main/kotlin/org/firestorm/deathproRemake/storage/config/UpdateCheckerConfig.kt src/main/resources/config.yml
```

- [ ] **Step 5: Build**

Run: `./gradlew build --no-daemon`
Expected: BUILD SUCCESSFUL. If `plugin.config` or a deleted class is still referenced, the compiler names the file; fix that reference and nothing else.

- [ ] **Step 6: Boot check**

Run the server in the background: `./gradlew runServer --no-daemon`, wait for the `[deathpro-remake] plugin started` log line, then stop the process. Expected: no stack trace; `run/plugins/deathpro-remake/config.yml` exists with the four sections, defaults, and comments; `messages.yml` is unchanged from the legacy path.

- [ ] **Step 7: Commit**

```bash
git add -A
git commit -m "feat: load config.yml through configurate"
```

### Task 4: Message facade over `config.messages`

**Files:**
- Modify (full rewrite): `src/main/kotlin/org/firestorm/deathproRemake/storage/config/MessageConfig.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/DeathproRemake.kt` (`loadConfig()` constructor arg, `reloadAllConfig()`)
- Delete: `common/constants/MessageConstants.kt`, `src/main/resources/messages.yml`

**Interfaces:**
- Consumes: `DeathProConfig.messages` from Task 3, `formatColor` from `common/extension` (existing).
- Produces: same public surface used today minus the unused helpers: `ghostTitle`, `ghostRespawned`, `ghostCantInteract`, `ghostCantCommand`, `ghostSubtitle(time: Int)`, `rawPrefix()`. `bareOrDefault` and the no-arg `ghostSubtitle` property are dropped; `get`/`bare` become private (grep shows no external callers).

- [ ] **Step 1: Rewrite `MessageConfig.kt`**

```kotlin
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
```

- [ ] **Step 2: Update `DeathproRemake.kt`**

`loadConfig()`: `messageConfig = MessageConfig(this)` becomes `messageConfig = MessageConfig(deathProConfig)`.
`reloadAllConfig()`: delete the `messageConfig.reload()` line; only `deathProConfig.reload()` remains.

- [ ] **Step 3: Delete the constants and the resource**

```bash
git rm src/main/kotlin/org/firestorm/deathproRemake/common/constants/MessageConstants.kt src/main/resources/messages.yml
```

- [ ] **Step 4: Build and boot check**

Run: `./gradlew build --no-daemon`
Expected: BUILD SUCCESSFUL.

Boot as in Task 3 Step 6 (delete `run/plugins/deathpro-remake/messages.yml` first for a clean check). Expected: no stack trace; `messages.yml` created with `prefix` and the `ghost` section plus comments.

- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "feat: load messages.yml through configurate"
```

### Task 5: Full verification pass

**Files:**
- Modify: only whatever a failed check points at (expected: none).

**Interfaces:**
- Consumes: the built plugin from Task 4.
- Produces: evidence for the spec's Verification section.

- [ ] **Step 1: Build and jar checks (automated)**

Run: `./gradlew build --no-daemon`
Expected: BUILD SUCCESSFUL.

```bash
echo "relocated=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'libs/configurate')"
echo "unrelocated=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'org/spongepowered' || true)"
echo "coroutines=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'kotlinx/coroutines' || true)"
```

Expected: `relocated` > 0, `unrelocated` = 0, `coroutines` = 0.

- [ ] **Step 2: Clean-boot file generation (Review Focus 1)**

Delete `run/plugins/deathpro-remake` entirely, boot, stop. Expected: `config.yml` and `messages.yml` created with defaults and comments.

- [ ] **Step 3: Missing key reappears (Review Focus 2, first half)**

Delete the `ghost.duration` key from `run/plugins/deathpro-remake/config.yml`, boot, stop. Expected: key back with `10`, other values and comments preserved.

- [ ] **Step 4: Byte-stable restarts (Review Focus 2, second half)**

Record `sha256sum run/plugins/deathpro-remake/config.yml`, boot and stop twice more. Expected: identical hash from the second boot on.

- [ ] **Step 5: Bad enum (Review Focus 3)**

Set `pose: typo`, boot, stop. Expected: a warning naming `corpse`, the file's `pose` line untouched (compare hash before/after boot), and no other section disturbed.

- [ ] **Step 6: Corrupt YAML (Review Focus 4)**

Append a syntactically broken line (e.g. `ghost: [unclosed`) to `config.yml`, boot, stop, restore the file. Expected: severe log naming `config.yml`, plugin started, file unchanged.

- [ ] **Step 7: Reload behavior (Review Focus 5, manual with the user)**

Ask the user to run in game: edit `ghost.duration` to another value and `/deathpro reload` (applies), then set `pose: typo` and `/deathpro reload` (corpse keeps its previous values; warning logged).

- [ ] **Step 8: Report**

Summarize automated results and hand the manual checklist to the user. Fix any failure in the owning task's file, rebuild, and re-run only the failed check.

---

## Self-review notes

- Spec coverage: dependencies/relocations (T1), model (T2), load algorithm + reload + state (T3), MessageConfig facade + deletions (T4), all seven spec verification steps (T5). Call-site changes limited to the two renamed properties plus the plugin lifecycle, matching the spec.
- No test steps exist because the repo has no test harness and the spec makes automated tests a non-goal; every task ends in a build/boot verification instead.
- Task 3 is deliberately the largest task: `DeathProConfig`, its two renamed call sites, and the lifecycle changes only compile together.
