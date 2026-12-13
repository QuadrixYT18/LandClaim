package de.quadrixyt.landclaim

import de.quadrixyt.landclaim.audit.AuditListener
import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.audit.Inspector
import de.quadrixyt.landclaim.claim.BulkClaims
import de.quadrixyt.landclaim.claim.ClaimIndex
import de.quadrixyt.landclaim.claim.ClaimRules
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.InactivityService
import de.quadrixyt.landclaim.claim.LandActions
import de.quadrixyt.landclaim.claim.LandConnectivityService
import de.quadrixyt.landclaim.claim.LandMergeService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.LandSplitService
import de.quadrixyt.landclaim.claim.Selections
import de.quadrixyt.landclaim.claim.limit.ClaimLimitService
import de.quadrixyt.landclaim.command.ClaimCommand
import de.quadrixyt.landclaim.command.ClaimContext
import de.quadrixyt.landclaim.command.Confirmations
import de.quadrixyt.landclaim.command.Replies
import de.quadrixyt.landclaim.command.UnclaimCommand
import de.quadrixyt.landclaim.command.argument.LandNameArgument
import de.quadrixyt.landclaim.command.argument.OfflinePlayerArgument
import de.quadrixyt.landclaim.command.argument.VisitTargetArgument
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.integration.LandClaimExpansion
import de.quadrixyt.landclaim.integration.UpdateService
import de.quadrixyt.landclaim.integration.bluemap.BlueMapLayer
import de.quadrixyt.landclaim.land.LandPermissionService
import de.quadrixyt.landclaim.menu.LandMenus
import de.quadrixyt.landclaim.menu.MenuContext
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.protection.ProtectionEngine
import de.quadrixyt.landclaim.protection.ProtectionState
import de.quadrixyt.landclaim.protection.listener.EntityProtectionListener
import de.quadrixyt.landclaim.protection.listener.MechanicsListener
import de.quadrixyt.landclaim.protection.listener.PlayerProtectionListener
import de.quadrixyt.landclaim.protection.listener.SessionListener
import de.quadrixyt.landclaim.rollback.RollbackConflictDetector
import de.quadrixyt.landclaim.rollback.RollbackExecutor
import de.quadrixyt.landclaim.rollback.RollbackPlanner
import de.quadrixyt.landclaim.rollback.RollbackService
import de.quadrixyt.landclaim.storage.AuditRepository
import de.quadrixyt.landclaim.storage.LandRepository
import de.quadrixyt.landclaim.storage.RollbackRepository
import de.quadrixyt.landclaim.storage.Schema
import de.quadrixyt.landclaim.storage.SqlDialect
import de.quadrixyt.landclaim.teleport.Teleports
import de.quadrixyt.landclaim.visual.ClaimVisualizer
import de.quadrixyt.qavlen.adventure.AdventureMessages
import de.quadrixyt.qavlen.commands.CommandDispatcher
import de.quadrixyt.qavlen.config.ConfigException
import de.quadrixyt.qavlen.language.Translations
import de.quadrixyt.qavlen.menu.paper.PaperMenus
import de.quadrixyt.qavlen.paper.PaperCommands
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.serialization.Configs
import de.quadrixyt.qavlen.serialization.TypedConfig
import de.quadrixyt.qavlen.storage.Database
import de.quadrixyt.qavlen.storage.DatabaseType
import org.bukkit.command.CommandSender
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Level

class LandClaimPlugin : JavaPlugin() {
    private var typedConfig: TypedConfig<LandClaimConfig>? = null
    private val fallbackConfig = LandClaimConfig()
    private lateinit var translations: Translations
    private lateinit var messages: Messages
    private lateinit var scheduler: PaperScheduler
    private lateinit var engine: ProtectionEngine

    private var database: Database? = null
    private var lands: LandService? = null
    private var audit: AuditService? = null
    private var rollback: RollbackService? = null
    private var updates: UpdateService? = null
    private var inactivity: InactivityService? = null
    private var guiMenus: PaperMenus? = null
    private var blueMap: BlueMapLayer? = null
    private var sqlDialect = SqlDialect.MARIADB

    @Volatile
    private var guardBlocking = false

    private val config: () -> LandClaimConfig = { typedConfig?.value ?: fallbackConfig }

    override fun onEnable() {
        scheduler = PaperScheduler(this)
        val configError = loadConfig()
        initializeMessages()

        val index = ClaimIndex()
        val permissions = LandPermissionService(config)
        engine = ProtectionEngine(
            permissions = permissions,
            messages = messages,
            config = config,
            logger = logger,
        )
        if (configError != null) {
            enterLockdown("Invalid configuration: $configError", null)
            return
        }

        try {
            val db = connect()
            database = db
            val dialect = SqlDialect.of(config().database.type)
            sqlDialect = dialect
            val applied = Schema.migrate(db, dialect)
            if (applied.isNotEmpty()) logger.info("Applied database migrations $applied")
            val auditRepository = AuditRepository(db, dialect)
            val landService =
                LandService(index, LandRepository(db, dialect, logger), auditRepository, db, logger, {
                    config().debug.logMutations
                }, { config().sync })
            lands = landService
            val loaded = landService.load()
            logger.info("Loaded $loaded lands with ${index.size} chunks")
            start(db, landService, index, permissions, auditRepository)
        } catch (exception: Exception) {
            enterLockdown("Claims could not be loaded", exception)
        }
    }

    private fun loadConfig(): String? = try {
        typedConfig = Configs.open<LandClaimConfig>(dataPath.resolve("config.yml")) {
            validator { it.violations() }
            environment("LANDCLAIM")
        }
        null
    } catch (exception: ConfigException) {
        logger.severe(exception.message)
        exception.message ?: "invalid configuration"
    }

    private fun connect(): Database {
        var settings = config().database
        val sqlite = settings.type == DatabaseType.SQLITE && settings.url == null
        if (sqlite) {
            val name = settings.database.let { if ('.' in it) it else "$it.db" }
            val file = Path.of(name).let { if (it.isAbsolute) it else dataPath.resolve(it) }
            settings = settings.copy(database = file.toString())
        }
        val builder = Database.builder(settings)
            .poolName("LandClaim")
            .forbidBlockingWhen { guardBlocking && server.isPrimaryThread }
        if (sqlite) {
            builder.property("foreign_keys", "true")
                .property("journal_mode", "WAL")
                .property("busy_timeout", "10000")
        }
        return builder.connect()
    }

    private fun start(
        db: Database,
        landService: LandService,
        index: ClaimIndex,
        permissions: LandPermissionService,
        auditRepository: AuditRepository,
    ) {
        engine.attach(landService)
        val connectivity = LandConnectivityService(index, landService)
        val claims = ClaimService(
            landService,
            index,
            connectivity,
            LandMergeService(permissions),
            LandSplitService(connectivity),
            config,
            logger,
        )
        val limits = ClaimLimitService(this, landService, config)
        val inactivityService = InactivityService(db, sqlDialect, landService, claims, limits, scheduler, config, logger)
        inactivity = inactivityService
        val auditService = AuditService(auditRepository, db, landService, scheduler, config, logger)
        audit = auditService
        val rollbackService = createRollbackService(db, landService, auditRepository, auditService)
        rollback = rollbackService
        val updateService = UpdateService(this, scheduler, messages, config)
        updates = updateService

        registerProtectionListeners(auditService, updateService, inactivityService)

        val replies = Replies(messages, logger)
        val actions = LandActions(claims, permissions, config)
        val confirmations = Confirmations(config)
        val rules = ClaimRules(config)
        val bulk = BulkClaims(landService, claims, limits, rules, messages, replies, config)
        register(bulk)
        val inspector = Inspector(landService, permissions, auditService, messages, replies, config)
        register(inspector)
        val paperMenus = PaperMenus(this)
        guiMenus = paperMenus
        val teleports = Teleports(server, scheduler, messages, config)
        val visualizer = ClaimVisualizer(landService, scheduler, config)
        val menuContext = MenuContext(
            server = server,
            lands = landService,
            actions = actions,
            permissions = permissions,
            messages = messages,
            replies = replies,
            scheduler = scheduler,
            menus = paperMenus,
            teleports = teleports,
            visualizer = visualizer,
            config = config,
        )
        val menus = LandMenus(menuContext)
        val context = ClaimContext(
            lands = landService,
            claims = claims,
            limits = limits,
            permissions = permissions,
            actions = actions,
            engine = engine,
            menus = menus,
            visualizer = visualizer,
            rules = rules,
            bulk = bulk,
            teleports = teleports,
            inspector = inspector,
            selections = Selections(landService),
            inactivity = inactivityService,
            audit = auditService,
            rollback = rollbackService,
            confirmations = confirmations,
            messages = messages,
            replies = replies,
            scheduler = scheduler,
            config = config,
            updates = updateService,
            reload = ::reload,
            status = ::status,
        )
        registerCommands(context, landService)

        startSynchronization(landService)

        registerIntegrations(landService, limits)

        auditService.start()
        rollbackService.start()
        updateService.start()
        inactivityService.start()
        server.onlinePlayers.forEach(inactivityService::seen)
        repairClaims(claims)

        guardBlocking = true
        logger.info("LandClaim is ready")
    }

    private fun initializeMessages() {
        translations = Translations.builder()
            .defaultLocale(Locale.forLanguageTag(config().language))
            .editableResources(javaClass.classLoader, "lang", listOf(Locale.GERMAN, Locale.ENGLISH), dataPath.resolve("lang"))
            .build()
        messages = Messages(AdventureMessages(translations))
    }

    private fun createRollbackService(
        db: Database,
        landService: LandService,
        auditRepository: AuditRepository,
        auditService: AuditService,
    ): RollbackService {
        val rollbackRepository = RollbackRepository(db, sqlDialect, config().sync.serverId)
        return RollbackService(
            server,
            RollbackPlanner(auditRepository, rollbackRepository, RollbackConflictDetector(db), config),
            RollbackExecutor(server, rollbackRepository, scheduler, config, logger),
            rollbackRepository,
            auditService,
            landService,
            scheduler,
            messages,
            config,
            logger,
        )
    }

    private fun registerProtectionListeners(
        auditService: AuditService,
        updateService: UpdateService,
        inactivityService: InactivityService,
    ) {
        engine.state = ProtectionState.READY
        register(
            PlayerProtectionListener(engine, config),
            EntityProtectionListener(engine, config),
            MechanicsListener(engine),
            AuditListener(auditService, engine, scheduler, config),
            SessionListener(engine, messages, config, {
                updateService.onJoin(it)
                inactivityService.seen(it)
            }, { inactivityService.seen(it) }),
        )
    }

    private fun registerCommands(context: ClaimContext, landService: LandService) {
        val dispatcher = CommandDispatcher(translations)
        dispatcher.argumentTypes.register(OfflinePlayerArgument(server))
        dispatcher.argumentTypes.register(LandNameArgument(landService))
        dispatcher.argumentTypes.register(VisitTargetArgument(server, landService))
        val commands = PaperCommands(this, dispatcher, messages.adventure)
        commands.register(ClaimCommand(context))
        commands.register(UnclaimCommand(context))
    }

    private fun startSynchronization(landService: LandService) {
        if (config().sync.enabled) {
            scheduler.asyncTimer(config().sync.interval, config().sync.interval) {
                landService.pollSync().exceptionally { error ->
                    logger.log(Level.WARNING, "Synchronising land changes from other servers failed", error)
                    0
                }
            }
        }
    }

    private fun registerIntegrations(landService: LandService, limits: ClaimLimitService) {
        if (config().blueMap.enabled && server.pluginManager.getPlugin("BlueMap") != null) {
            registerBlueMap(landService)
        }
        if (server.pluginManager.getPlugin("PlaceholderAPI") != null) {
            registerPlaceholders(landService, limits)
        }
    }

    private fun repairClaims(claims: ClaimService) {
        claims.repair().whenComplete { corrections, error ->
            when {
                error != null -> logger.log(Level.SEVERE, "Consistency check of lands failed", error)
                corrections > 0 -> logger.warning("Corrected $corrections inconsistent lands")
            }
        }
    }

    private fun registerPlaceholders(landService: LandService, limits: ClaimLimitService) {
        try {
            if (LandClaimExpansion(
                    this,
                    landService,
                    limits,
                    engine,
                    messages,
                ).register()
            ) {
                logger.info("Registered PlaceholderAPI placeholders")
            }
        } catch (exception: LinkageError) {
            logger.log(Level.WARNING, "PlaceholderAPI is installed but not compatible", exception)
        }
    }

    private fun registerBlueMap(landService: LandService) {
        try {
            blueMap = BlueMapLayer(landService, scheduler, config, logger).also { it.start() }
            logger.info("Showing lands on BlueMap")
        } catch (exception: LinkageError) {
            logger.log(Level.WARNING, "BlueMap is installed but not compatible", exception)
        }
    }

    private fun register(vararg listeners: Listener) {
        listeners.forEach { server.pluginManager.registerEvents(it, this) }
    }

    private fun enterLockdown(reason: String, error: Exception?) {
        logger.log(Level.SEVERE, "$reason. LandClaim is in LOCKDOWN: non-admins cannot join and protected actions are denied.", error)
        if (!config().admin.lockdownOnLoadFailure && typedConfig != null) {
            logger.severe("lockdown-on-load-failure is disabled: disabling LandClaim. Claims are NOT protected!")
            server.pluginManager.disablePlugin(this)
            return
        }
        engine.state = ProtectionState.LOCKDOWN
        register(
            PlayerProtectionListener(engine, config),
            EntityProtectionListener(engine, config),
            MechanicsListener(engine),
            SessionListener(engine, messages, config, {}),
        )
        server.onlinePlayers.filter { !it.hasPermission(config().admin.lockdownBypassPermission) }
            .forEach { it.kick(messages.render(it, "protection.lockdown-kick")) }
    }

    private fun reload(): String? {
        val current = typedConfig ?: return "configuration was never loaded; restart the server"
        return try {
            current.reload()
            translations.reload()
            updates?.start()
            null
        } catch (exception: ConfigException) {
            exception.message ?: "invalid configuration"
        }
    }

    private fun status(sender: CommandSender) {
        val landService = lands
        messages.send(
            sender,
            "admin.status",
            mapOf(
                "state" to engine.state.name,
                "lands" to (landService?.all()?.size ?: 0),
                "chunks" to (landService?.all()?.sumOf { it.size } ?: 0),
                "version" to pluginMeta.version,
            ),
        )
    }

    override fun onDisable() {
        if (::engine.isInitialized) engine.state = ProtectionState.LOCKDOWN
        guardBlocking = false
        rollback?.stop()
        updates?.close()
        inactivity?.close()
        guiMenus?.close()
        blueMap?.close()
        lands?.close()
        audit?.close()
        database?.close()
    }
}
