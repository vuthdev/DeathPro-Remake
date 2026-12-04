# SkinsRestorer Corpse-Skin Support Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Corpses wear the player's SkinsRestorer-selected skin when SR is installed, falling back to the GameProfile texture and then Steve.

**Architecture:** One presence-gated hook (`SkinsRestorerHook`) resolves a player's SR skin through the SR 15 API; `CorpseService.spawnCorpse` consults it before the existing GameProfile/Steve fallbacks. Absent or incompatible SR leaves behavior unchanged.

**Tech Stack:** Kotlin 2.4.0, Paper 1.21.1, `net.skinsrestorer:skinsrestorer-api:15.12.6` (compileOnly, CodeMC repo already present).

**Spec:** `docs/superpowers/specs/2026-12-04-skinsrestorer-support-design.md` (approved).

## Global Constraints

- **Never run the local Paper server** (repo `AGENTS.md`): verification is `./gradlew build --no-daemon`, jar inspection, grep gates only.
- SR artifact exact: `net.skinsrestorer:skinsrestorer-api:15.12.6`, `compileOnly` — **never bundled** into the shadow jar.
- `plugin.yml`: add `SkinsRestorer` to `softdepend` (after nLogin).
- API calls always inside `runCatching`; failures return `null` (never a death-event crash).
- Keep `version=1.2.6`; commit style `feat:`.

## Review Focus

Inputs no automated test covers; each is pinned by a step in the owning task.

1. SR absent -> hook returns false without caching, corpse skin falls back to profile/Steve, and no `NoClassDefFoundError` reaches the death event -> Task 2 read-through step of `spawnCorpse` + Task 1 jar check (SR classes unbundled make missing-SR the natural state of every dev boot).
2. SR present but API major != 15 -> exactly one warning, hook inactive thereafter (cached) -> Task 1 code pins the cache + single warning.
3. `getPlayerSkin` throws (`DataRequestException`) or linkage fails -> `null`, GameProfile fallback, no crash -> `runCatching` in `skinFor`, pinned in Task 1 code.
4. Lookup order SR -> profile -> Steve (SR wins when both exist) -> Task 2 grep step on `spawnCorpse`.
5. SR API classes are `compileOnly` and absent from the shadow jar -> Task 1 jar check.

---

### Task 1: Dependency, softdepend, and the hook

**Files:**
- Modify: `build.gradle.kts` (dependencies block)
- Modify: `src/main/resources/plugin.yml` (softdepend)
- Create: `src/main/kotlin/org/firestorm/deathproRemake/integration/skins/SkinsRestorerHook.kt`

**Interfaces:**
- Consumes: `NpcSkinData(skinTexture: String, skinSignature: String?)` from `model/NpcSkinData.kt` (existing).
- Produces, consumed by Task 2: `SkinsRestorerHook.isPresent(): Boolean` and `SkinsRestorerHook.skinFor(player: Player): NpcSkinData?`.

- [ ] **Step 1: Add the dependency**

In `dependencies { }` next to the other `compileOnly` entries:

```kotlin
compileOnly("net.skinsrestorer:skinsrestorer-api:15.12.6")
```

- [ ] **Step 2: Add the softdepend entry**

In `plugin.yml`, append `  - SkinsRestorer` to the `softdepend` list (after `  - nLogin`).

- [ ] **Step 3: Create the hook**

```kotlin
package org.firestorm.deathproRemake.integration.skins

import net.skinsrestorer.api.SkinsRestorerProvider
import net.skinsrestorer.api.VersionProvider
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.firestorm.deathproRemake.common.extension.clogger
import org.firestorm.deathproRemake.model.NpcSkinData

// Presence-gated like the auth hooks: resolves the player's SkinsRestorer-selected
// skin for corpse rendering. Without SR (or with an incompatible major API) the
// corpse falls back to the GameProfile texture, then the default skin.
class SkinsRestorerHook {
    private var present: Boolean? = null
    private var warned = false

    fun isPresent(): Boolean {
        present?.let { return it }

        val pluginEnabled = Bukkit.getPluginManager().getPlugin("SkinsRestorer")?.isEnabled == true
        if (!pluginEnabled) return false

        val resolved = runCatching {
            SkinsRestorerProvider.get()
            VersionProvider.isCompatibleWith("15")
        }.getOrDefault(false)
        present = resolved

        if (!resolved && !warned) {
            warned = true
            clogger.warn("SkinsRestorer found but its API is not compatible with major 15; corpse skins fall back to the player profile")
        }
        return resolved
    }

    fun skinFor(player: Player): NpcSkinData? {
        if (!isPresent()) return null

        return runCatching {
            SkinsRestorerProvider.get().skinStorage
                .getPlayerSkin(player.name, true)
                .map { NpcSkinData(it.skinProperty.value, it.skinProperty.signature) }
                .orElse(null)
        }.getOrNull()
    }
}
```

(Note: positional `true` — Kotlin does not allow named arguments on Java methods. `getPlayerSkin` returns `Optional<MojangSkinDataResult>`; its `skinProperty` carries the signed texture value/signature pair.)

- [ ] **Step 4: Build and jar check**

Run:
```bash
./gradlew build --no-daemon
echo "sr_bundled=$(unzip -l build/libs/deathpro-remake-1.2.6.jar | grep -c 'net/skinsrestorer' || true)"
unzip -p build/libs/deathpro-remake-1.2.6.jar plugin.yml | grep -A 10 softdepend
```
Expected: BUILD SUCCESSFUL; `sr_bundled=0` (compileOnly must not bundle); plugin.yml shows `SkinsRestorer` in softdepend.

- [ ] **Step 5: Commit**

```bash
git add build.gradle.kts src/main/resources/plugin.yml src/main/kotlin/org/firestorm/deathproRemake/integration/skins/SkinsRestorerHook.kt
git commit -m "feat: add SkinsRestorer hook for corpse skins"
```

### Task 2: Corpse lookup order

**Files:**
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/service/CorpseService.kt` (`spawnCorpse`, lines ~35-60)

**Interfaces:**
- Consumes: `SkinsRestorerHook.skinFor(player)` from Task 1.
- Produces: nothing new.

- [ ] **Step 1: Insert the SR-first lookup**

In `CorpseService`: add the field `private val skinsRestorerHook = SkinsRestorerHook()` and the import. Replace the existing texture/skin selection block:

```kotlin
val texture = userProfile.textureProperties.firstOrNull { it.name == "textures" }

val skin = skinsRestorerHook.skinFor(player)
    ?: texture?.let { NpcSkinData(it.value, it.signature) }
    ?: NpcSkinData(DefaultSkins.STEVE_VALUE, DefaultSkins.STEVE_SIGNATURE)
```

- [ ] **Step 2: Build and grep gates (Review Focus 1 + 4)**

Run:
```bash
./gradlew build --no-daemon
rg -n "skinsRestorerHook.skinFor" src/main/kotlin/org/firestorm/deathproRemake/service/CorpseService.kt
rg -n "NpcSkinData\(DefaultSkins" src/main/kotlin/org/firestorm/deathproRemake/service/CorpseService.kt
```
Expected: BUILD SUCCESSFUL; both greps hit, with `skinFor` above the Steve fallback (SR -> profile -> Steve order).

- [ ] **Step 3: Commit**

```bash
git add -A
git commit -m "feat: prefer SkinsRestorer skin for corpses"
```

---

## Self-review notes

- Spec coverage: dependency (T1), softdepend (T1), hook (T1), lookup order (T2). All five Review Focus items pinned to steps.
- No test harness exists; the check file / grep / jar pattern from the DB plan continues (no local server, per AGENTS.md).
- Proportion: the plan is barely longer than the spec, matching a two-file feature.
