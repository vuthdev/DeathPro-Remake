package org.firestorm.deathproRemake.service

import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.GameRule
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.scheduler.BukkitTask
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.base.BaseService
import org.firestorm.deathproRemake.common.constants.BaseConstants
import org.firestorm.deathproRemake.common.extension.color
import org.firestorm.deathproRemake.manager.CountdownStore
import org.firestorm.deathproRemake.manager.GhostTaskManager
import org.firestorm.deathproRemake.model.GhostState
import org.firestorm.deathproRemake.repository.GhostCache
import org.firestorm.deathproRemake.repository.GhostRepository
import org.firestorm.deathproRemake.repository.PendingDeathInvRepository
import org.firestorm.deathproRemake.storage.database.Db
import java.time.Duration
import java.util.UUID

class GhostService(override val plugin: DeathproRemake): BaseService(plugin) {

    fun enterGhostMode(player: Player, deathLocation: Location, respawnLocation: Location) {
        val countdownSeconds = config.ghost.duration

        val ghostState = GhostState(
            playerUuid = player.uniqueId,
            deathLocation = deathLocation,
            respawnLocation = respawnLocation,
            remainingSeconds = countdownSeconds,
            expiresAt = null
        )
        applyGhostEffect(player, true)
//        player.teleportAsync(deathLocation.clone().add(0.0, 1.5, 0.0))

        val task = startCountdown(player, ghostState)
        GhostTaskManager.add(player.uniqueId, task.taskId)
        GhostRepository.insert(ghostState)
        GhostCache.add(player.uniqueId)
    }

//    fun pauseGhostMode(player: Player, currentRemaining: Long) {
//        GhostTaskManager.cancel(player.uniqueId)
//
//        val state = GhostRepository.get(player)
//        GhostRepository.insert(state.copy(remainingSeconds = currentRemaining))
//    }

    fun restoreGhostMode(player: Player) {
        val playerUuid = player.uniqueId

        Db.async {
            val state = GhostRepository.get(playerUuid) ?: return@async

            scheduler.runTask(plugin, Runnable {
                if (!player.isOnline) return@Runnable

                if (state.isExpired) {
                    finishGhostMode(player, state)
                    return@Runnable
                }

                applyGhostEffect(player, isApply = true)

                player.teleportAsync(state.deathLocation)

                if (!GhostTaskManager.isActive(playerUuid)) {
                    val task = startCountdown(player, state)
                    GhostTaskManager.add(playerUuid, task.taskId)
                }

                val remaining = state.remainingSeconds.toInt()
                val title = messageConfig.ghostTitle
                val subTitle = messageConfig.ghostSubtitle(remaining)

                player.showTitle(
                    Title.title(
                        title,
                        subTitle,
                        Title.Times.times(
                            Duration.ofSeconds(2),
                            Duration.ofSeconds(5),
                            Duration.ofSeconds(2)
                        )
                    )
                )
            })
        }
    }

    /** Remove ghost visual/effect flags without deleting the saved ghost state. Used on logout so a ghosted player doesn't stay invisible/flying/invulnerable across re-login. */
    fun removeGhostEffects(player: Player) {
        applyGhostEffect(player, isApply = false)
    }

    fun exitGhostMode(uuid: UUID) {
        val player = Bukkit.getPlayer(uuid) ?: return

        Db.async {
            val ghost = GhostRepository.get(uuid) ?: return@async

            scheduler.runTask(plugin, Runnable {
                if (!player.isOnline) return@Runnable
                finishGhostMode(player, ghost)
            })
        }
    }

    /*
     ==============================
     ====== PRIVATE FUNCTION ======
     ==============================
     */

    private fun finishGhostMode(player: Player, ghost: GhostState) {
        val playerUuid = player.uniqueId

        GhostTaskManager.cancel(playerUuid)
        GhostRepository.delete(playerUuid)
        GhostCache.remove(playerUuid)

        val keepInventory = player.world.getGameRuleValue(GameRule.KEEP_INVENTORY)

        if (keepInventory == true) {
            Db.async {
                val invBytes = PendingDeathInvRepository.load(playerUuid)
                PendingDeathInvRepository.remove(playerUuid)
                scheduler.runTask(plugin, Runnable {
                    if (!player.isOnline) return@Runnable
                    invBytes?.let { player.inventory.contents = ItemStack.deserializeItemsFromBytes(it) }
                })
            }
        }

        applyGhostEffect(player, false)

        player.teleportAsync(ghost.respawnLocation)
        val title = Title.title(
            messageConfig.ghostRespawned,
            "".color(),
            Title.Times.times(
                Duration.ofSeconds(0),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2)
            )
        )
        player.showTitle(title)
    }

    private fun startCountdown(player: Player, state: GhostState): BukkitTask {
        val uuid = player.uniqueId
        var remaining = state.remainingSeconds
        lateinit var task: BukkitTask

        CountdownStore.set(uuid, remaining)

        task = scheduler.runTaskTimer(plugin, Runnable {
            if (!player.isOnline) {
                val live = CountdownStore.remove(uuid) ?: remaining
                GhostRepository.updateRemaining(uuid, live)
                task.cancel()
                return@Runnable
            }

            if (remaining <= 0) {
                task.cancel()
                CountdownStore.remove(uuid)
                exitGhostMode(uuid)
                return@Runnable
            }

            val title = Title.title(
                messageConfig.ghostTitle,
                messageConfig.ghostSubtitle(remaining.toInt()),
                Title.Times.times(
                    Duration.ofSeconds(0),
                    Duration.ofSeconds(3),
                    Duration.ofSeconds(0)
                )
            )
            player.showTitle(title)
            // player.sendActionBar(Component.text("§7Respawning in §f${remaining}s §7— Shift to respawn now"))

            remaining--
            CountdownStore.set(uuid, remaining)

            // save current record
            if (remaining % BaseConstants.SAVE_INTERVAL_SECONDS == 0L) {
                val snapshot = remaining
                GhostRepository.updateRemaining(uuid, snapshot)
            }
        }, 0L, 20L)

        return task
    }

    private fun applyGhostEffect(player: Player, isApply: Boolean) {
        if (isApply) {
            player.apply {
                gameMode = GameMode.SURVIVAL
                allowFlight = true
                isFlying = true
                isInvisible = true
                isInvulnerable = true
                foodLevel = 20
                saturation = 20f
                health = player.getAttribute(Attribute.GENERIC_MAX_HEALTH)?.value ?: 20.0
                isSilent = true
            }

            // clear mob target
            player.world.getNearbyEntities(player.location, 32.0, 32.0, 32.0)
                .filterIsInstance<Mob>()
                .forEach { mob ->
                    if (mob.target == player) mob.target = null
                }

        } else {
            player.apply {
                allowFlight = false
                isFlying = false
                isInvisible = false
                isInvulnerable = false
                isSilent = false
            }
        }
    }
}