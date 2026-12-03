# Config refactor: Configurate + Kotlin data classes

Date: 2026-12-03
Status: Draft for review

## Intent

Replace the hand-written Bukkit YAML wrappers and the string-keyed message constants with typed Kotlin data classes loaded through Configurate. Kotlin code becomes the single source of truth for defaults, comments, and structure. Adding a new setting becomes one property with a default and a comment, and the YAML files update themselves on the next start.

## Why

- Today every new option is written twice (YAML plus a wrapper class) with hardcoded key strings.
- Defaults live in both code and the resource YAML, so they drift.
- Nothing validates values; bad values are accepted silently.
- `messages.yml` is copied only on first run, so new default messages never reach existing servers.
- `kotlinx-serialization-json` is already present, but YAML needs a mapper that supports comments and Kotlin data classes, which Configurate provides.

## Goals

- One source of truth: defaults, comments, and structure live in Kotlin data classes.
- `config.yml` and `messages.yml` are created on first start and updated (missing keys added) on later starts. Plugin-managed comments are written; comments the user added on untouched keys are preserved.
- Typed access with compile-time property names.
- Enums parsed case-insensitively (`SLEEPING`, `sleeping`). Configurate's default `EnumValueSerializer` already does this through `EnumLookup`, so no custom serializer is needed.
- A whole-file YAML syntax error does not stop the plugin: it boots with all defaults and logs a severe error.
- Per-section failure isolation: one bad value logs a warning and falls back to that section's defaults without rewriting the file.
- `/deathpro reload` reloads both files.
- No gameplay behavior change.

## Non-goals

- No in-game editor and no per-value set command.
- No migration framework beyond adding missing keys.
- No automated test suite (no test harness exists in this repo); verification is build plus a local Paper run.
- No change to `deathpro.db`, ghost, corpse, or auth logic.

## Approaches considered

1. **Configurate + Kotlin data classes (chosen).**
   - Pros: one source of truth, comments from annotations, Kotlin data class support, defaults auto-copied, mature library.
   - Cons: new dependency and shading work.
2. **Bukkit YAML + typed snapshots + auto-merge (no dependency).**
   - Pros: no new dependency.
   - Cons: custom merge and comment sync code, and still two places to edit per option.
3. **Keep current wrappers, add defaults merge and validation only.**
   - Pros: smallest change.
   - Cons: does not fix the manual property work.

## Dependencies

```kotlin
implementation("org.spongepowered:configurate-yaml:4.2.0")
implementation("org.spongepowered:configurate-extra-kotlin:4.2.0")
```

Transitive: `configurate-core`, `io.leangen.geantyref`, `net.kyori:option`, `error_prone_annotations`, `checker-qual`, `kotlin-reflect` (already present), `kotlinx-coroutines-core-jvm` (runtime).

Shadow relocations:

```kotlin
relocate("org.spongepowered.configurate", "org.firestorm.deathproRemake.libs.configurate")
relocate("io.leangen.geantyref", "org.firestorm.deathproRemake.libs.geantyref")
```

`configurate-yaml` already relocates its internal SnakeYAML copy, so it will not clash with Bukkit's SnakeYAML. Exclude `kotlinx-coroutines-core-jvm`: it is only used by Configurate's Flow extras, which this plugin does not use. If a `NoClassDefFoundError` appears in testing, include it instead.

## Model

`storage/config/Settings.kt`:

```kotlin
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
```

Nested classes:

```kotlin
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

Configurate maps camelCase to kebab-case, so `updateChecker` becomes `update-checker` and `allowChat` becomes `allow-chat`. Existing files stay valid.

`storage/config/Messages.kt`:

```kotlin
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

The unused `MessageConstants.Corpse` entries are dropped.

## Loading

`storage/config/DeathProConfig.kt` becomes the manager. It owns two `YamlConfigurationLoader`s (one per file) built like:

```kotlin
YamlConfigurationLoader.builder()
    .path(plugin.dataFolder.toPath().resolve("config.yml"))
    .header("DeathPro Remake settings. Missing keys are added automatically.")
    .defaultOptions {
        it.serializers { b -> b.registerAnnotatedObjects(objectMapperFactory()) }
    }
    .build()
```

`objectMapperFactory()` comes from `configurate-extra-kotlin` and adds Kotlin data class support. Configurate's default `shouldCopyDefaults` and `implicitInitialization` are already true.

Load algorithm per file:

1. `val root = loader.load()`. If the file cannot be parsed at all (YAML syntax error), log a severe error with the file path and message, boot with all defaults, and skip saving. The user's broken file is never overwritten.
2. For each top-level section, read it with `root.node("ghost").get(Ghost::class.java)`, and so on.
3. Call `sanitized()` on numeric values; if a value changed, log a warning.
4. If a section threw, log the warning with the file and node path. On first start, that section stays at its defaults. On `/deathpro reload`, the previously active values for that section are kept so live behavior does not jump unexpectedly. A later restart always uses defaults for failed sections. Either way, saving is skipped so the user's file is untouched.
5. If every section loaded cleanly, write each section back with `root.node(key).set(...)` and `loader.save(root)`. This is what adds missing keys and comments. Saving happens on every clean load; because Configurate writes deterministically in data-class order, the file reformats once after upgrading and is then byte-stable across restarts. Comments on keys the plugin manages are applied with `commentIfAbsent`, so user comments on existing keys survive.

Both files follow the same pattern. `messages.yml` has a `prefix` scalar and a `ghost` section.

Reload: `reload()` reruns the same load and swaps the volatile section values. Services read `config.ghost.duration` at call time, so they pick up new values without restart.

State:

```kotlin
@Volatile var auth: Auth = Auth(); private set
@Volatile var ghost: Ghost = Ghost(); private set
@Volatile var corpse: Corpse = Corpse(); private set
@Volatile var updateChecker: UpdateChecker = UpdateChecker(); private set
@Volatile var messages: Messages = Messages(); private set
```

## Call-site changes

- `BaseService.config` and `BaseListener.config` keep working, so `config.ghost.duration` is unchanged.
- `AuthGate`: `plugin.deathProConfig.authConfig.enabled` becomes `plugin.deathProConfig.auth.enabled`.
- `OnJoinListener`: `config.updateCheckerConfig.enabled` becomes `config.updateChecker.enabled` (same for `notifyOps`).
- `MessageConfig` keeps its entire public API (`ghostTitle`, `ghostSubtitle(time)`, `ghostRespawned`, `ghostCantInteract`, `ghostCantCommand`, `rawPrefix`, `get`, `bare`) as thin wrappers over `config.messages`, so `GhostService`, `OnChatListener`, `OnPlayerCommandListener`, `UpdateChecker`, and `DeathProCommand` call sites are unchanged. The two unused helpers (`bareOrDefault` and the no-argument `ghostSubtitle` property) are dropped. `MessageConfig` is constructed with the `DeathProConfig` instance and stays valid across reloads.
- `DeathproRemake`: remove both `saveDefaultConfig()` calls; `deathProConfig = DeathProConfig(this)` loads both files in its init; `messageConfig = MessageConfig(deathProConfig)`; `reloadAllConfig()` calls `deathProConfig.reload()` only.

## Files deleted

- `storage/config/ConfigSection.kt`
- `storage/config/AuthConfig.kt`
- `storage/config/GhostConfig.kt`
- `storage/config/CorpseConfig.kt`
- `storage/config/UpdateCheckerConfig.kt`
- `common/constants/MessageConstants.kt`
- `src/main/resources/config.yml`
- `src/main/resources/messages.yml`

## Verification

1. `./gradlew build --no-daemon` passes.
2. The shadow jar contains relocated Configurate classes and no top-level `org/spongepowered/configurate`.
3. `runServer` on a clean data folder: `config.yml` and `messages.yml` are created with comments and defaults.
4. Delete one key, restart, confirm it reappears with its default and that existing comments survive.
5. Set `pose: typo`, restart, confirm a warning is logged, the section falls back to `SLEEPING`, and the file is not rewritten.
6. Corrupt `config.yml` with bad YAML syntax, restart, confirm a severe error is logged, the plugin still starts with defaults, and the file is not rewritten.
7. `/deathpro reload` applies an edited `duration` without a restart.

## Left to the builder

- Exact comment wording for each key.
- Whether to log invalid values through `clogger` or `plugin.logger` (either is fine, be consistent).
