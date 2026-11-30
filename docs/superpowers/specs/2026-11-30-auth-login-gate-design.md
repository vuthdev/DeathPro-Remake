# Auth-gated ghost restore — design

Date: 2026-11-30

## Intent and why

A player who disconnects while in ghost mode is restored by `OnJoinListener.kt:21-28`: after 10 ticks it calls `restoreCorpse` and `restoreGhostMode`. On a server with an auth plugin that restore happens before the player logs in, so the ghost state overlaps the unauthenticated state.

There is a second, harder conflict: while a player is in `GhostCache`, `OnPlayerCommandListener` cancels every command and `OnChatListener` can cancel chat. A returning ghost therefore cannot even type `/login`. Delaying restore alone would deadlock them.

The feature makes the plugin auth-aware when an auth plugin is installed: hold ghost restoration until login completes, and let the player authenticate in the meantime.

## Goals

- Auto-detect AuthMe and nLogin and defer ghost restore until the player is authenticated.
- Let a pending player use commands and chat so authentication is possible.
- Preserve today's behavior when auth is disabled or no auth plugin is present.
- After login, restore the same state as today (ghost effects, teleport to death location, resumed countdown, visual title).
- Clean up pending state on quit and on plugin disable.

## Non-goals

- Generic support for arbitrary auth plugins via reflection or config-declared API methods. Adding a third plugin means writing one more adapter class.
- Changes to the ghost database schema or to countdown arithmetic.
- Adding a test framework or CI changes.

## Anti-goals (what would make this a failure)

- Ghost effects or the ghost countdown becoming active before the player has logged in.
- A pending player being unable to run `/login` or use chat-based login because of ghost restrictions.
- Ghost state being lost if the player disconnects while pending.
- Ghost mode being restored twice (once on join and once on login).

## Constraints

- The only restore trigger is `OnJoinListener.kt:21-28` (10-tick delay, then `restoreCorpse` + `restoreGhostMode`).
- Ghost state is authoritative in the SQLite `ghosts` table plus the in-memory `GhostCache`; runtime tasks/countdowns are in-memory only.
- All ghost restrictions read `Player.isGhost()` (`common/extension/PlayerExtension.kt:6-8`).
- `restoreGhostMode` (`GhostService.kt:55-100`) already does its own async DB read, main-thread hop, and `isOnline` recheck, so a second trigger from a main-thread tick is safe.
- AuthMe API: `fr.xephi:authme:5.7.0` from `https://repo.codemc.io/repository/maven-releases/`; `AuthMeApi.getInstance()` can be null before AuthMe is initialized.
- nLogin API: `com.nickuc.login:api:10.4` from `https://repo.nickuc.com/maven2/`; `nLoginAPI.getApi().isAuthenticated(name)`. (The repo directory is named `nlogin-api`, but the published artifactId is `api`.)
- Build uses Gradle 9.5 / Kotlin 2.4 / JDK 21 toolchain and targets Paper 1.21.1. No tests currently exist; CI runs `./gradlew build`.

## Approaches considered

1. **Login-event callbacks.** Listen to each plugin's login event and restore from there. Rejected: AuthMe has both `LoginEvent` and session-restore paths, and nLogin has its own events; event ordering and session/auto-login would still need a fallback.
2. **Polling auth state (chosen).** A small hook interface exposing "is this player authenticated"; a 1-second task restores when it becomes true. Chosen because it covers every login path (password, session restore, auto-login, chat-based login) without depending on plugin event classes, at the cost of up to ~1 second extra delay.
3. **Hybrid events + polling.** Instant restore plus a polling safety net. Rejected as unnecessary extra state and code for no visible gain.

## Decided design

### Configuration

Add an `auth` section to `config.yml` with `enabled: true`. Add a matching `AuthConfig : ConfigSection` under `storage/config`, wired into `DeathProConfig` so `/deathpro reload` picks it up. When disabled, behavior is exactly as today.

### Auth hooks

New package `integration/auth` containing:

- `AuthHook` interface: `val pluginName`, `fun isPresent(): Boolean`, `fun isAuthenticated(player: Player): Boolean`.
- `AuthMeHook`: presence via Bukkit plugin manager, then `AuthMeApi.getInstance()?.isAuthenticated(player) ?: false`.
- `NLoginHook`: presence via Bukkit plugin manager, then `nLoginAPI.getApi().isAuthenticated(player.name)`.

Hooks must not touch their plugin's API classes unless `isPresent()` is true, so servers without those plugins never load the API classes.

### Gate and pending state

An `AuthGate` service owns the enabled flag, the list of hooks, and a `ConcurrentHashMap.newKeySet<UUID>()` of players awaiting login.

- `isEnabled()` = config enabled AND at least one hook present.
- `shouldDefer(player)` = enabled AND no present hook reports the player authenticated.
- `markPending(uuid)` / `clear(uuid)` / `isPending(uuid)`.
- `tick()` (main thread, every 20 ticks): for each pending uuid, clear it if the player is offline; otherwise, if authenticated, clear it and call `ghostService.restoreGhostMode(player)`. Re-check `player.isOnline` and `player.isGhost()` before restoring.

`AuthGate` is created after config load in `DeathproRemake`, and its tick task is scheduled in `onEnable`. Pending entries are cleared in `onDisable`.

### Join flow

`OnJoinListener.kt:21-28` keeps its 10-tick delay and its `restoreCorpse` call unchanged. Only `restoreGhostMode` becomes conditional:

- If `authGate.shouldDefer(player)`: mark pending, log at fine level, skip ghost restore.
- Otherwise restore immediately, exactly as today.

`restoreCorpse` stays outside the gate: corpse visibility is global and already shown to everyone online, and gating it would hide graves from other players until an unrelated player logs in.

### Letting the player log in

Add `Player.isActiveGhost()` in `common/extension/PlayerExtension.kt`: `isGhost() && !authGate.isPending(uniqueId)`. Switch the restriction listeners (`OnGhostStateListener`, `OnChatListener`, `OnPlayerCommandListener`) from `isGhost()` to `isActiveGhost()`.

While pending, none of the ghost effects have been applied yet (restore was skipped), so lifting these restrictions only removes our own blockers; the auth plugin remains responsible for restricting an unauthenticated player.

### Quit flow

Clear the pending uuid at the very top of `OnQuitListener.onQuit`, before its existing `CountdownStore.remove(...) ?: return` early return. Ghost row and remaining-seconds persistence are unchanged, so quitting while pending does not lose ghost state.

### Build and plugin metadata

- `build.gradle.kts`: add the two repositories and two `compileOnly` dependencies listed in Constraints. They must stay `compileOnly` because the plugin server supplies them at runtime.
- `plugin.yml`: add `AuthMe` and `nLogin` to `softdepend` so the hooks can detect initialized APIs.

### Failure handling

- Auth plugin present but API not initialized yet: `isAuthenticated` returns false, restore stays pending until it becomes true.
- Player never logs in: pending entry is removed on quit; ghost row waits for the next join.
- Server/plugin restart: in-memory pending entries disappear; ghost row survives and is re-evaluated on the next join.
- No auth plugin or auth disabled: join restore is unchanged, and no hook API class is touched.

## Verification

- `./gradlew build` must pass (compile plus shadowJar).
- Manual smoke test with `./gradlew runServer` and an AuthMe or nLogin jar installed:
  1. Die, quit while still ghost, rejoin: no ghost effects/countdown before login.
  2. Confirm `/login` and chat work while pending.
  3. After login, confirm effects, teleport, countdown, and title resume exactly once.
  4. Quit while pending, rejoin, confirm ghost state was not lost.
  5. Remove/disable the auth plugin: confirm the original 10-tick join restore still works.
- No automated tests are added because the project has no test framework; this is a deliberate scope call, not an oversight.

## Files touched

- `build.gradle.kts`
- `src/main/resources/plugin.yml`
- `src/main/resources/config.yml`
- `storage/config/AuthConfig.kt` (new)
- `storage/config/DeathProConfig.kt`
- `integration/auth/AuthHook.kt`, `AuthMeHook.kt`, `NLoginHook.kt`, `AuthGate.kt` (new)
- `eventlistener/OnJoinListener.kt`
- `eventlistener/OnQuitListener.kt`
- `common/extension/PlayerExtension.kt`
- `eventlistener/OnGhostStateListener.kt`, `OnChatListener.kt`, `OnPlayerCommandListener.kt`
- `DeathproRemake.kt`

## Left to the implementer

- Exact naming/package placement of the gate service to match existing conventions.
- Log messages and their level (fine level for "restore deferred until login").
- Whether the tick task is its own scheduler task or folded into an existing periodic task, as long as it runs on the main thread every ~1 second.
