package org.firestorm.deathproRemake

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder
import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin
import org.firestorm.deathproRemake.annotations.handler.CommandRegistry
import org.firestorm.deathproRemake.commands.DeathProCommand
import org.firestorm.deathproRemake.common.constants.BaseConstants
import org.firestorm.deathproRemake.common.extension.clogger
import org.firestorm.deathproRemake.common.extension.color
import org.firestorm.deathproRemake.eventlistener.OnChatListener
import org.firestorm.deathproRemake.eventlistener.OnDeathListener
import org.firestorm.deathproRemake.eventlistener.OnGhostStateListener
import org.firestorm.deathproRemake.eventlistener.OnJoinListener
import org.firestorm.deathproRemake.eventlistener.OnPlayerCommandListener
import org.firestorm.deathproRemake.eventlistener.OnPostRespawnListener
import org.firestorm.deathproRemake.eventlistener.OnQuitListener
import org.firestorm.deathproRemake.eventlistener.OnRespawnListener
import org.firestorm.deathproRemake.eventlistener.SpawnMessageSuppressor
import org.firestorm.deathproRemake.integration.auth.AuthGate
import org.firestorm.deathproRemake.manager.CorpseTaskManager
import org.firestorm.deathproRemake.manager.GhostTaskManager
import org.firestorm.deathproRemake.common.utils.UpdateChecker
import org.firestorm.deathproRemake.manager.CountdownStore
import org.firestorm.deathproRemake.repository.GhostCache
import org.firestorm.deathproRemake.repository.GhostRepository
import org.firestorm.deathproRemake.service.CorpseService
import org.firestorm.deathproRemake.service.GhostService
import org.firestorm.deathproRemake.storage.config.DeathProConfig
import org.firestorm.deathproRemake.storage.config.MessageConfig
import org.firestorm.deathproRemake.storage.database.DatabaseManager
import org.firestorm.deathproRemake.storage.database.DbExecutor
import org.firestorm.deathproRemake.storage.database.table.GhostTable
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.concurrent.TimeUnit

class DeathproRemake : JavaPlugin() {
    companion object {
        lateinit var instance: DeathproRemake
            private set
    }

    lateinit var deathProConfig: DeathProConfig
        private set
    lateinit var messageConfig: MessageConfig
        private set
    lateinit var ghostService: GhostService
        private set
    lateinit var packetApi: PacketEventsAPI<*>
        private set
    lateinit var corpseService: CorpseService
        private set
    lateinit var updateChecker: UpdateChecker
        private set
    lateinit var authGate: AuthGate
        private set

    override fun onLoad() {
        PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this))
        PacketEvents.getAPI().load()

        registerPacketListener()
    }

    override fun onEnable() {
        instance = this
        saveDefaultConfig()

        PacketEvents.getAPI().init();
        packetApi = PacketEvents.getAPI()

        // connect to DB
        DatabaseManager(this).connect()

        loadConfig()

        authGate = AuthGate(this)

        registerListener()
        registerService()

        CommandRegistry.scan(this, DeathProCommand(this, corpseService))

        if (deathProConfig.updateCheckerConfig.enabled) {
            checkUpdate()
        }

        // load all ghost from db into cache
        loadAllGhostsIntoCache()

        Bukkit.getScheduler().runTaskTimer(this, Runnable { authGate.tick() }, 20L, 20L)

        Bukkit.getScheduler().runTaskTimerAsynchronously(this, Runnable {
            val snapshot = CountdownStore.snapshot()
            if (snapshot.isNotEmpty()) {
                DbExecutor.submit { GhostRepository.flushRemaining(snapshot) }
            }
        }, 600L, 600L)

        clogger.info("&aplugin started".color())
    }

    override fun onDisable() {
        clogger.info("&cplugin stopped".color())

        if (::authGate.isInitialized) authGate.clearAll()

        // clear corpse task
        CorpseTaskManager.cancelAll()
        GhostTaskManager.cancelAll()

        CountdownStore.snapshot().takeIf { it.isNotEmpty() }?.let {
            GhostRepository.flushRemaining(it)
        }

        PacketEvents.getAPI().terminate()

        DbExecutor.shutdown()
        DbExecutor.awaitTermination(5, TimeUnit.SECONDS)
    }

    fun loadConfig() {
        saveDefaultConfig()
        deathProConfig = DeathProConfig(this)
        messageConfig = MessageConfig(this)
    }

    fun reloadAllConfig() {
        deathProConfig.reload()
        messageConfig.reload()
    }

    fun registerListener() {
        OnDeathListener(this).register()
        OnRespawnListener(this).register()
        OnPostRespawnListener(this).register()
        OnJoinListener(this).register()
        OnQuitListener(this).register()
        OnGhostStateListener(this).register()
        OnPlayerCommandListener(this).register()
        OnChatListener(this).register()
    }

    fun registerPacketListener() {
        SpawnMessageSuppressor().register()
//        CheckIndexListener().register()
    }

    fun registerService() {
        ghostService = GhostService(this)
        corpseService = CorpseService(this)
    }

    fun checkUpdate() {
        updateChecker = UpdateChecker(
            this,
            BaseConstants.GITHUB_USER,
            BaseConstants.GITHUB_REPO
        )
        updateChecker.check()
    }

    fun loadAllGhostsIntoCache() {
        val uuids = transaction {
            GhostTable
                .select(GhostTable.playerUuid)
                .map { it[GhostTable.playerUuid] }
        }

        uuids.forEach(GhostCache::add)
    }
}
