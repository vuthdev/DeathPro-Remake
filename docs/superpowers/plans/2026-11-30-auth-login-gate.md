# Auth-gated ghost restore Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Defer ghost-mode restoration on rejoin until an AuthMe or nLogin player has authenticated, while letting that player use commands and chat to log in.

**Architecture:** A `AuthGate` service holds two plugin-specific hooks that expose only "is this player authenticated?"; a 1-second main-thread task resolves pending players and restores ghost mode once authenticated. `OnJoinListener` skips ghost restore for pending players, and ghost restriction listeners use a new `isActiveGhost()` predicate that is false while a player is pending login. Corpse restore and ghost persistence are untouched.

**Tech Stack:** Kotlin 2.4, Gradle 9.5, JDK 21 toolchain, Paper 1.21.1, Exposed 1.3 + SQLite, AuthMe API 5.7.0 (`compileOnly`), nLogin API 10.4 (`compileOnly`).

**Spec:** `docs/superpowers/specs/2026-11-30-auth-login-gate-design.md`

## Global Constraints

- JDK **21** toolchain; Paper API **1.21.1-R0.1-SNAPSHOT**; Gradle **9.5.0**.
- AuthMe dependency: `fr.xephi:authme:5.7.0` from `https://repo.codemc.io/repository/maven-releases/` — **compileOnly**.
- nLogin dependency: `com.nickuc.login:api:10.4` from `https://repo.nickuc.com/maven2/` — **compileOnly**.
- Both plugins are `softdepend`, never `depend`; no auth plugin may be required to run.
- Hook implementations must not touch their plugin's API classes unless `isPresent()` is true.
- Do not change the `ghosts` table, countdown arithmetic, or `restoreGhostMode`'s internal behavior.
- `corpseService.restoreCorpse(player)` stays on the original join path and is never gated.
- No test framework exists and adding one is out of scope; verification is `./gradlew build` plus a manual `runServer` checklist.
- **Do not commit, push, or open PRs.** The user's global rules forbid it; no task includes a commit step.

## Review Focus

These are the failure modes the spec implies that no compile check will catch. Each is pinned to a verification step in Task 5.

1. Returning ghost is unauthenticated: must show no ghost effects and no countdown before login — Task 5, step with AuthMe installed.
2. Pending player is blocked by `OnPlayerCommandListener`/`OnChatListener`: must be able to run `/login` and chat — Task 5, login-command check.
3. Player quits while pending: pending entry must be cleared and ghost row preserved for the next join — Task 5, quit-while-pending check.
4. Session restore / auto-login path: ghost mode must restore exactly once when `isAuthenticated` turns true — Task 5, session check.
5. No auth plugin installed or `auth.enabled: false`: original 10-tick join restore must be unchanged — Task 5, no-auth check.

---

### Task 1: Auth API dependencies and soft dependencies

**Files:**
- Modify: `build.gradle.kts` (repositories block lines 10-14, dependencies block lines 16-33)
- Modify: `src/main/resources/plugin.yml` (softdepend list lines 8-13)

**Interfaces:**
- Consumes: nothing.
- Produces: AuthMe and nLogin API classes available on the compile classpath; `AuthMe` and `nLogin` loaded before this plugin when installed.

- [ ] **Step 1: Add the two Maven repositories**

In `build.gradle.kts`, inside `repositories { ... }`, add:
```kotlin
maven("https://repo.codemc.io/repository/maven-releases/")
maven("https://repo.nickuc.com/maven2/")
```

- [ ] **Step 2: Add the two compileOnly dependencies**

In `build.gradle.kts`, inside `dependencies { ... }`, add:
```kotlin
compileOnly("fr.xephi:authme:5.7.0")
compileOnly("com.nickuc.login:api:10.4")
```

- [ ] **Step 3: Add soft dependencies**

In `src/main/resources/plugin.yml`, add `- AuthMe` and `- nLogin` to the `softdepend` list. Keep the existing six entries untouched.

- [ ] **Step 4: Verify build and dependency resolution**

Run: `./gradlew build --no-daemon`
Expected: `BUILD SUCCESSFUL`, with `:compileKotlin` executing without unresolved-reference errors.

---

### Task 2: Auth configuration section

**Files:**
- Modify: `src/main/resources/config.yml`
- Create: `src/main/kotlin/org/firestorm/deathproRemake/storage/config/AuthConfig.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/storage/config/DeathProConfig.kt`

**Interfaces:**
- Consumes: `ConfigSection(config, path)` with `protected fun boolean(key: String, default: Boolean)` from `storage/config/ConfigSection.kt:5-13`.
- Produces: `DeathProConfig.authConfig: AuthConfig`, with `AuthConfig.enabled: Boolean` (default `true`).

- [ ] **Step 1: Add config key**

Add to `src/main/resources/config.yml`:
```yaml
auth:
  enabled: true
```

- [ ] **Step 2: Create `AuthConfig`**

Create `AuthConfig.kt` in `storage/config`, extending `ConfigSection` with path `"auth"` and one property:
```kotlin
val enabled get() = boolean("enabled", true)
```
Follow the `class AuthConfig(config: FileConfiguration) : ConfigSection(config, "auth")` style of `GhostConfig.kt:5-10`.

- [ ] **Step 3: Wire into `DeathProConfig`**

Add `lateinit var authConfig: AuthConfig private set` and assign `authConfig = AuthConfig(cfg)` inside the existing private `load()` method, so `/deathpro reload` refreshes it.

- [ ] **Step 4: Verify build**

Run: `./gradlew compileKotlin --no-daemon`
Expected: `BUILD SUCCESSFUL`.

---

### Task 3: Auth hooks and gate service

**Files:**
- Create: `src/main/kotlin/org/firestorm/deathproRemake/integration/auth/AuthHook.kt`
- Create: `src/main/kotlin/org/firestorm/deathproRemake/integration/auth/AuthMeHook.kt`
- Create: `src/main/kotlin/org/firestorm/deathproRemake/integration/auth/NLoginHook.kt`
- Create: `src/main/kotlin/org/firestorm/deathproRemake/integration/auth/AuthGate.kt`

**Interfaces:**
- Consumes: `DeathProConfig.authConfig.enabled` (Task 2); `GhostService.restoreGhostMode(player: Player)`; `Player.isGhost()`; `Bukkit.getPlayer(uuid)`.
- Produces:
  - `interface AuthHook { val pluginName: String; fun isPresent(): Boolean; fun isAuthenticated(player: Player): Boolean }`
  - `class AuthGate(private val plugin: DeathproRemake)` with `fun isEnabled(): Boolean`, `fun shouldDefer(player: Player): Boolean`, `fun markPending(uuid: UUID)`, `fun clear(uuid: UUID)`, `fun isPending(uuid: UUID): Boolean`, `fun clearAll()`, `fun tick()`.

- [ ] **Step 1: Write `AuthHook`**

Declare the interface exactly as in Interfaces. Import `org.bukkit.entity.Player`.

- [ ] **Step 2: Write `AuthMeHook`**

Constructor: `class AuthMeHook(private val plugin: JavaPlugin) : AuthHook`.
- `pluginName = "AuthMe"`.
- `isPresent()`: `Bukkit.getPluginManager().getPlugin(pluginName)?.isEnabled == true`.
- `isAuthenticated(player)`: `AuthMeApi.getInstance()?.isAuthenticated(player) ?: false` (handles the API not being initialized yet).

Keep the `AuthMeApi` reference inside the method body only; do not store it in a field.

- [ ] **Step 3: Write `NLoginHook`**

Constructor: `class NLoginHook : AuthHook`.
- `pluginName = "nLogin"`.
- `isPresent()`: same plugin-manager check as `AuthMeHook`.
- `isAuthenticated(player)`: `nLoginAPI.getApi().isAuthenticated(player.name)`.

Keep the `nLoginAPI` reference inside the method body only.

- [ ] **Step 4: Write `AuthGate`**

Hold `private val hooks: List<AuthHook> = listOf(AuthMeHook(plugin), NLoginHook())` and `private val pending = ConcurrentHashMap.newKeySet<UUID>()`.
- `isEnabled()`: false unless `plugin.deathProConfig.authConfig.enabled` and at least one hook reports `isPresent()`.
- `shouldDefer(player)`: false unless `isEnabled()`; then true when no present hook returns `isAuthenticated(player) == true`.
- `markPending`, `clear`, `isPending`, `clearAll`: plain operations on `pending`.
- `tick()`: snapshot `pending`; for each uuid, `clear(uuid)` if `Bukkit.getPlayer(uuid) == null`; else if `shouldDefer(player)` is false, `clear(uuid)` first and then, if `player.isOnline && player.isGhost()`, call `plugin.ghostService.restoreGhostMode(player)`. Clearing before restoring prevents a second restore on the next tick.

- [ ] **Step 5: Verify build**

Run: `./gradlew compileKotlin --no-daemon`
Expected: `BUILD SUCCESSFUL`.

---

### Task 4: Wire gate into join, quit, restrictions, and lifecycle

**Files:**
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/common/extension/PlayerExtension.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnGhostStateListener.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnChatListener.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnPlayerCommandListener.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnJoinListener.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/eventlistener/OnQuitListener.kt`
- Modify: `src/main/kotlin/org/firestorm/deathproRemake/DeathproRemake.kt`

**Interfaces:**
- Consumes: `AuthGate.shouldDefer/markPending/clear/isPending/clearAll/tick` (Task 3).
- Produces: `Player.isActiveGhost(): Boolean`; `DeathproRemake.authGate: AuthGate`.

- [ ] **Step 1: Add `isActiveGhost()` extension**

In `PlayerExtension.kt`, add `fun Player.isActiveGhost(): Boolean = isGhost() && !DeathproRemake.instance.authGate.isPending(uniqueId)`. Leave `isGhost()` unchanged.

- [ ] **Step 2: Switch restriction listeners to `isActiveGhost()`**

Replace `isGhost()` with `isActiveGhost()` in all 12 handlers of `OnGhostStateListener.kt`, in `OnChatListener.kt:13`, and in `OnPlayerCommandListener.kt:15`. Update imports accordingly. Do not change any other listener.

- [ ] **Step 3: Gate the join restore**

In `OnJoinListener.kt:22-27`, keep `restoreCorpse(player)` as the first call in the delayed runnable. Immediately after it, add:
```kotlin
if (p.authGate.shouldDefer(player)) {
    p.authGate.markPending(player.uniqueId)
    return@Runnable
}
p.ghostService.restoreGhostMode(player)
```
Keep the existing `if (!player.isOnline) return@Runnable` guard and 10-tick delay.

- [ ] **Step 4: Clear pending on quit**

In `OnQuitListener.onQuit`, add `p.authGate.clear(uuid)` as the first statement, before `val live = CountdownStore.remove(uuid) ?: return` so the early return cannot skip cleanup.

- [ ] **Step 5: Create and schedule the gate in the plugin lifecycle**

In `DeathproRemake`:
- Add `lateinit var authGate: AuthGate`.
- In `onEnable()`, after `loadConfig()` and before `registerListener()`, assign `authGate = AuthGate(this)`.
- In the existing periodic-task area (`onEnable`, after `loadAllGhostsIntoCache()`), schedule `Bukkit.getScheduler().runTaskTimer(this, { authGate.tick() }, 20L, 20L)` so it runs on the main thread every second (`DeathproRemake` has no `scheduler` property; its existing timers use `Bukkit.getScheduler()`, see `DeathproRemake.kt:89-94`).
- In `onDisable()`, call `authGate.clearAll()` before the scheduler/DB teardown.

- [ ] **Step 6: Verify build**

Run: `./gradlew build --no-daemon`
Expected: `BUILD SUCCESSFUL`, including `:shadowJar`.

---

### Task 5: Manual end-to-end verification

**Files:** none (verification only). Run `./gradlew build --no-daemon` once first; then use `./gradlew runServer` with an AuthMe or nLogin jar placed in the local test server's `plugins/` folder.

**Interfaces:**
- Consumes: all behavior from Tasks 1-4.
- Produces: evidence that the five Review Focus cases behave as specified.

- [ ] **Step 1: Deferred restore**

Die, then disconnect while still in ghost mode. Reconnect and log in with AuthMe/nLogin still unauthenticated.
Expected: no ghost flight, invisibility, countdown title, or teleport before authentication; the player sees the auth login prompt.

- [ ] **Step 2: Login is possible while pending**

While still unauthenticated, run `/login <password>` and (if the auth server uses chat login) send the login in chat.
Expected: neither command nor chat is cancelled by DeathPro; auth accepts the login.

- [ ] **Step 3: Restore happens once after login**

After successful login, wait about 1 second.
Expected: ghost effects and countdown title appear exactly once, player is at the death location, and the remaining seconds match what was saved at quit. A second title/restore must not occur on the following tick.

- [ ] **Step 4: Session restore / auto-login**

Enable the auth plugin's session feature, disconnect as a ghost, and reconnect so authentication is automatic.
Expected: ghost mode restores automatically within ~1 second, with no manual `/login` and exactly one restore.

- [ ] **Step 5: Quit while pending**

Disconnect before logging in while marked pending, then reconnect and log in.
Expected: ghost state survives (no lost row), and restore happens after login on the new session. No stale pending entry from the old session affects the new one.

- [ ] **Step 6: No-auth behavior unchanged**

Remove/disable the auth plugin (or set `auth.enabled: false`), die, disconnect as ghost, reconnect.
Expected: original 10-tick restore occurs, ghost effects and countdown resume immediately, and nothing depends on auth plugin classes being present at runtime.
