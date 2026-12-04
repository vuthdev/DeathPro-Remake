# SkinsRestorer corpse-skin support design

Date: 2026-12-04
Status: Approved (short design, discussed in session)

## Intent

Corpses currently wear Steve when the player's GameProfile lacks a signed `textures` property — common with nLogin premium-hybrid setups and `/skin` selections supplied by SkinsRestorer at packet level. Resolve the corpse skin through SkinsRestorer when it is installed, falling back to today's behavior otherwise.

## Why

- `UserProfileUtil.createProfile` reads only the player's GameProfile; SkinsRestorer's selected skin may not be present there.
- Players' custom `/skin` choices should carry onto their corpse.

## Goals

- Corpse skin lookup order: SkinsRestorer skin -> GameProfile texture -> Steve default.
- Presence-gated like the auth hooks: without SkinsRestorer (or with an incompatible major API), nothing changes.
- Every SR API call guarded; failures mean "no skin", never a death-event crash.

## Non-goals

- No config toggle (presence-gated instead).
- No runtime skin refresh of already-spawned corpses (skin snapshots at death, as today).
- No support for SR major 14 or proxies without the backend API plugin (hook stays inactive).

## Design

1. `build.gradle.kts`: `compileOnly("net.skinsrestorer:skinsrestorer-api:15.12.6")` — CodeMC repo already present.
2. `plugin.yml`: add `SkinsRestorer` to `softdepend`.
3. New `integration/skins/SkinsRestorerHook.kt`:
   - `isPresent()`: plugin `SkinsRestorer` enabled AND `SkinsRestorerProvider.get()` accessible AND `VersionProvider.isCompatibleWith("15")` (result cached).
   - `skinFor(player: Player): NpcSkinData?`: `skinsRestorer.skinStorage.getPlayerSkin(player.name, allowExpired = true)` -> `MojangSkinDataResult.skinProperty` -> `NpcSkinData(value, signature)`; whole body in `runCatching`, null on any failure.
4. `CorpseService.spawnCorpse`: lookup order SkinsRestorer -> GameProfile texture -> Steve.

## Verification

Per repo `AGENTS.md`: `./gradlew build --no-daemon`, jar inspection (SR api classes NOT in the jar — compileOnly), grep gates. Runtime skin behavior deferred to the owner's server.

## Left to the builder

- Exact log wording if SR is present but the API major is incompatible (one warning, once).
