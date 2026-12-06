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
import org.firestorm.deathproRemake.eventlistener.OnCorpseChunkListener
import org.firestorm.deathproRemake.repository.CorpseRegistry
import org.firestorm.deathproRemake.repository.CorpseRepository
import org.firestorm.deathproRemake.common.utils.IDGeneratorUtil
import org.firestorm.deathproRemake.eventlistener.OnDeathListener
import org.firestorm.deathproRemake.eventlistener.OnGhostStateListener
import org.firestorm.deathproRemake.eventlistener.OnJoinListener
import org.firestorm.deathproRemake.eventlistener.OnNLoginAuthenticateListener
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
import org.firestorm.deathproRemake.storage.database.Db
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

        PacketEvents.getAPI().init();
        packetApi = PacketEvents.getAPI()

        // connect to DB
        Db.connect(this)
        IDGeneratorUtil.seedBelow(CorpseRepository.lowestIdOnMain())

        loadConfig()

        authGate = AuthGate(this)

        // Warn if auth is enabled but no local auth plugin (e.g., nLogin/AuthMe on proxy)
        authGate.warnIfAuthOnProxy()

        registerListener()
        registerService()

        CommandRegistry.scan(this, DeathProCommand(this, corpseService))

        if (deathProConfig.updateChecker.enabled) {
            checkUpdate()
        }

        // load all ghost from db into cache
        loadAllGhostsIntoCache()

        corpseService.loadAll()

        Bukkit.getScheduler().runTaskTimer(this, Runnable { authGate.tick() }, 20L, 20L)

        Bukkit.getScheduler().runTaskTimerAsynchronously(this, Runnable {
            val snapshot = CountdownStore.snapshot()
            if (snapshot.isNotEmpty()) {
                GhostRepository.flush(snapshot)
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
        CorpseRegistry.clear()

        CountdownStore.snapshot().takeIf { it.isNotEmpty() }?.let {
            GhostRepository.flushNow(it)
        }

        PacketEvents.getAPI().terminate()

        Db.shutdown()
        Db.awaitTermination(5, TimeUnit.SECONDS)
    }

    fun loadConfig() {
        deathProConfig = DeathProConfig(this)
        messageConfig = MessageConfig(deathProConfig)
    }

    fun reloadAllConfig() {
        deathProConfig.reload()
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
        OnCorpseChunkListener(this).register()

        // nLogin authentication event listener — only registered when nLogin is present
        if (Bukkit.getPluginManager().getPlugin("nLogin")?.isEnabled == true) {
            OnNLoginAuthenticateListener(this).register()
        }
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
        val uuids = Db.queryOnMain {
            GhostTable
                .select(GhostTable.playerUuid)
                .map { it[GhostTable.playerUuid] }
        }

        uuids.forEach(GhostCache::add)
    }
}
