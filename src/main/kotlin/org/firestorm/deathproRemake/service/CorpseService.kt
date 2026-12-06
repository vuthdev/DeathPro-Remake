package org.firestorm.deathproRemake.service

import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose
import com.github.retrooper.packetevents.protocol.player.Equipment
import com.github.retrooper.packetevents.protocol.player.TextureProperty
import com.github.retrooper.packetevents.protocol.player.UserProfile
import io.papermc.paper.command.brigadier.argument.ArgumentTypes.player
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.GameRule
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.base.BaseService
import org.firestorm.deathproRemake.common.constants.BaseConstants
import org.firestorm.deathproRemake.common.constants.DefaultSkins
import org.firestorm.deathproRemake.common.extension.fromPlayerEquipment
import org.firestorm.deathproRemake.common.utils.CorpseNames
import org.firestorm.deathproRemake.common.utils.IDGeneratorUtil
import org.firestorm.deathproRemake.common.utils.LocationUtil
import org.firestorm.deathproRemake.common.utils.UserProfileUtil
import org.firestorm.deathproRemake.integration.skins.SkinsRestorerHook
import org.firestorm.deathproRemake.manager.CorpseTaskManager
import org.firestorm.deathproRemake.model.CorpseState
import org.firestorm.deathproRemake.model.NpcSkinData
import org.firestorm.deathproRemake.model.PlayerEquipment
import org.firestorm.deathproRemake.packets.CorpsePacketManager
import org.firestorm.deathproRemake.repository.CorpseRegistry
import org.firestorm.deathproRemake.repository.CorpseRepository
import org.firestorm.deathproRemake.storage.config.CorpsePose
import org.firestorm.deathproRemake.storage.database.Db
import java.time.Duration
import java.util.UUID

class CorpseService(override val plugin: DeathproRemake): BaseService(plugin) {

    private val skinsRestorerHook = SkinsRestorerHook()

    fun spawnCorpse(player: Player) {
        val userProfile = UserProfileUtil.createProfile(player)
        val entityId = IDGeneratorUtil.generateId()
        val groundLocation = LocationUtil.calculateGroundLocation(player.location)
        val inventory = player.inventory
        val equipment = PlayerEquipment(
            mainHand = inventory.itemInMainHand,
            offHand = inventory.itemInOffHand,
            helmet = inventory.helmet,
            chestplate = inventory.chestplate,
            leggings = inventory.leggings,
            boots = inventory.boots
        )

        val texture = userProfile.textureProperties.firstOrNull { it.name == "textures" }

        val skin = skinsRestorerHook.skinFor(player)
            ?: texture?.let { NpcSkinData(it.value, it.signature) }
            ?: NpcSkinData(DefaultSkins.STEVE_VALUE, DefaultSkins.STEVE_SIGNATURE)

        val countdownSeconds = config.corpse.duration

        val corpse = CorpseState(
            corpseId = entityId,
            playerName = player.name,
            playerUuid = player.uniqueId,
            location = groundLocation,
            skin = skin,
            remainingSeconds = countdownSeconds,
            equipment = equipment,
            expiresAt = null
        )

        CorpseRepository.insert(corpse)
        CorpseRegistry.add(corpse)

        val task = startDestroyEntity(corpse)
        CorpseTaskManager.add(corpse.corpseId, taskId = task.taskId)

        showToViewersOfChunk(corpse)
    }

    // Visibility is handled by the chunk listener; this only resumes paused countdowns.
    fun restoreCorpse(player: Player) {
        Db.async {
            val state = CorpseRepository.loadActive()

            scheduler.runTask(plugin, Runnable {
                if (!player.isOnline) return@Runnable

                state.forEach { corpse ->
                    when {
                        corpse.isExpired -> {
                            CorpseTaskManager.cancel(corpse.corpseId)
                            CorpseRepository.delete(corpse.corpseId)
                            despawn(corpse.corpseId)
                        }
                        !CorpseTaskManager.isActive(corpse.corpseId) -> {
                            val task = startDestroyEntity(corpse)
                            CorpseTaskManager.add(corpse.corpseId, taskId = task.taskId)
                        }
                    }
                }
            })
        }
    }

    // Countdowns stay paused until the owner rejoins (see restoreCorpse); only visibility is restored here.
    fun loadAll() {
        Db.async {
            val active = CorpseRepository.loadActive().filterNot { it.isExpired }

            scheduler.runTask(plugin, Runnable {
                active.forEach { corpse ->
                    CorpseRegistry.add(corpse)
                    showToViewersOfChunk(corpse)
                }
            })
        }
    }

    fun showCorpsesInChunk(viewer: Player, chunk: Chunk) {
        CorpseRegistry.corpses.inChunk(chunk.world.name, chunk.x, chunk.z)
            .forEach { showCorpse(viewer, it) }
    }

    private fun showToViewersOfChunk(corpse: CorpseState) {
        val location = corpse.location
        val world = location.world ?: return
        val chunkKey = Chunk.getChunkKey(location)

        world.players
            .filter { it.isChunkSent(chunkKey) }
            .forEach { showCorpse(it, corpse) }
    }

    private fun showCorpse(viewer: Player, corpse: CorpseState) {
        val userProfile = UserProfile(
            UUID.randomUUID(),
            corpse.playerName,
            listOf(TextureProperty("textures", corpse.skin.skinTexture, corpse.skin.skinSignature))
        )

        sendPacketEntity(viewer, corpse.equipment.fromPlayerEquipment(), userProfile, corpse.corpseId, corpse.location)
    }

    private fun despawn(corpseId: Int) {
        CorpseRegistry.corpses.remove(corpseId)

        val destroyEntity = CorpsePacketManager.destroyEntity(corpseId)
        Bukkit.getOnlinePlayers().forEach { playerManager.sendPacket(it, destroyEntity) }

        val removeTeam = CorpsePacketManager.removeNPCNameTeam(CorpseNames.forEntity(corpseId))
        CorpseRegistry.sentTeams.removeCorpse(corpseId)
            .mapNotNull { Bukkit.getPlayer(it) }
            .forEach { playerManager.sendPacket(it, removeTeam) }
    }

    fun sendPacketEntity(viewerPlayer: Player, equipment: List<Equipment>, userProfile: UserProfile, entityId: Int, location: Location) {
        val pose = if (config.corpse.pose == CorpsePose.SWIMMING) EntityPose.SWIMMING else EntityPose.SLEEPING
        val createEntityMetadata = CorpsePacketManager.createEntityData(entityId, pose)
        val npcName = CorpseNames.forEntity(entityId)
        val npcProfile = UserProfile(
            UUID.randomUUID(),              // fresh UUID per corpse so clients don't reuse a cached name
            npcName,
            userProfile.textureProperties   // keeps the skin
        )
        val createPlayerInfo = CorpsePacketManager.createPlayerInfo(npcProfile)

        val yOffset = when (pose) {
            EntityPose.SWIMMING  -> -0.4
            else                 -> 0.0
        }

        val locationForPose = location.clone().apply {
            y += yOffset
        }

        val spawnEntity = CorpsePacketManager.createSpawnPacket(npcProfile, entityId, locationForPose)

        val removePlayerInfo = CorpsePacketManager.removePlayerInfo(npcProfile)
        val hideNPCName = CorpsePacketManager.hideNPCName(npcName, npcName)
        val applyEquipment = CorpsePacketManager.createEntityEquipment(equipment, entityId)

        playerManager.sendPacket(viewerPlayer, createPlayerInfo)
        playerManager.sendPacket(viewerPlayer, spawnEntity)
        playerManager.sendPacket(viewerPlayer, createEntityMetadata)

        // only apply if items not empty
        applyEquipment?.let { playerManager.sendPacket(viewerPlayer, it) }

        scheduler.runTaskLater(plugin, Runnable {
            playerManager.sendPacket(viewerPlayer, removePlayerInfo)
            // The corpse may have expired during the delay; a team created now would never be removed.
            if (CorpseRegistry.corpses.contains(entityId) &&
                CorpseRegistry.sentTeams.markSent(viewerPlayer.uniqueId, entityId)) {
                playerManager.sendPacket(viewerPlayer, hideNPCName)
            }
        }, 10L)
    }

    private fun startDestroyEntity(state: CorpseState): BukkitTask {
        val corpseId = state.corpseId
        val ownerUuid = state.playerUuid
        var remaining = state.remainingSeconds
        lateinit var task: BukkitTask

        task = scheduler.runTaskTimer(plugin, Runnable {
//            val currentPlayer = Bukkit.getPlayer(ownerUuid)
//
//            if (currentPlayer == null || !currentPlayer.isOnline) {
//                task.cancel()
//                return@Runnable
//            }

            if (remaining <= 0L) {
                despawn(corpseId)
                CorpseRepository.delete(corpseId)
                CorpseTaskManager.remove(corpseId)
                task.cancel()
                return@Runnable
            }

            // save record in pdc
            //PdcCorpseRepository.save(player, remaining)
            if (remaining % BaseConstants.SAVE_INTERVAL_SECONDS == 0L) {
                val snapshot = remaining
                CorpseRepository.updateRemainingSeconds(corpseId, ownerUuid, snapshot)
            }

            --remaining
        }, 0L, 20L)

        return task
    }
}