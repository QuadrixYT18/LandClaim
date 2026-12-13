package de.quadrixyt.landclaim.config

import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.qavlen.config.ConfigViolation
import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Configuration
import de.quadrixyt.qavlen.serialization.NotBlank
import de.quadrixyt.qavlen.serialization.Pattern
import de.quadrixyt.qavlen.serialization.Range
import de.quadrixyt.qavlen.storage.DatabaseSettings
import de.quadrixyt.qavlen.storage.DatabaseType
import de.quadrixyt.qavlen.updater.UpdateChannel
import java.time.Duration

@Configuration(
    "LandClaim configuration",
    "All values are validated on load; an invalid file is rejected and the previous values stay active.",
)
data class LandClaimConfig(
    @Comment("Default language for console and players whose client language has no translation (de or en).")
    @Pattern("de|en")
    val language: String = "de",
    @Comment(
        "MARIADB or SQLITE. With SQLITE, database is the file name inside the plugin folder (e.g. landclaim.db);",
        "host, port, username and password are ignored. Several servers sharing claims need MariaDB.",
    )
    val database: DatabaseSettings = DatabaseSettings(
        type = DatabaseType.MARIADB,
        database = "landclaim",
        username = "landclaim",
        poolSize = 6,
        queryTimeout = Duration.ofSeconds(15),
    ),
    @Comment("Fallback limits for players without landclaim.limit.* permissions.")
    val limits: LimitSettings = LimitSettings(),
    @Comment("World rules. 'default' applies to every world without an entry in 'overrides' (key = world name).")
    val worlds: WorldSettings = WorldSettings(),
    val claims: ClaimSettings = ClaimSettings(),
    @Comment("Flag defaults for new lands and whether land managers may change them.")
    val flags: Map<LandFlag, FlagRule> = defaultFlags(),
    @Comment("Flag values outside of claims (wilderness).")
    val wildernessFlags: Map<LandFlag, Boolean> = LandFlag.entries.associateWith { true },
    @Comment("Default permissions of the roles. Lands can override them. OWNER always has every permission.")
    val roles: Map<LandRole, List<LandPermission>> = defaultRoles(),
    val protection: ProtectionSettings = ProtectionSettings(),
    val teleport: TeleportSettings = TeleportSettings(),
    @Comment("/claim auto and /claim radius.")
    val bulkClaims: BulkClaimSettings = BulkClaimSettings(),
    @Comment("Lands of players who have not been online for a long time are released automatically.")
    val inactivity: InactivitySettings = InactivitySettings(),
    @Comment("Lands on the BlueMap web map, if BlueMap is installed.")
    val blueMap: BlueMapSettings = BlueMapSettings(),
    @Comment("Animated particle borders shown with /claim map.")
    val visualization: VisualizationSettings = VisualizationSettings(),
    val audit: AuditSettings = AuditSettings(),
    val rollback: RollbackSettings = RollbackSettings(),
    val admin: AdminSettings = AdminSettings(),
    val updateChecker: UpdateCheckerSettings = UpdateCheckerSettings(),
    @Comment("Several servers sharing one database. Every server needs its own server-id.")
    val sync: SyncSettings = SyncSettings(),
    val debug: DebugSettings = DebugSettings(),
) {
    fun flagDefault(flag: LandFlag): Boolean = flags[flag]?.default ?: false

    fun flagEditable(flag: LandFlag): Boolean = flags[flag]?.editable ?: false

    fun roleDefaults(role: LandRole): Set<LandPermission> = when (role) {
        LandRole.OWNER -> LandPermission.entries.toSet()
        else -> roles[role].orEmpty().toSet()
    }

    fun worldRules(worldName: String): WorldRules = worlds.overrides[worldName] ?: worlds.default

    fun violations(): List<ConfigViolation> = buildList {
        val sqlite = database.type == DatabaseType.SQLITE
        if (database.type == DatabaseType.POSTGRESQL && database.url == null) add(ConfigViolation("database.type", "use MARIADB or SQLITE"))
        database.url?.let {
            if (!it.startsWith("jdbc:mariadb:") && !it.startsWith("jdbc:mysql:") && !it.startsWith("jdbc:sqlite:")) {
                add(ConfigViolation("database.url", "must be a MariaDB or SQLite JDBC URL"))
            }
        }
        if (!sqlite && database.poolSize !in 2..50) add(ConfigViolation("database.pool-size", "must be between 2 and 50"))
        if (sqlite && sync.enabled) add(ConfigViolation("sync.enabled", "several servers need a shared MariaDB, not SQLite"))
        roles[LandRole.VISITOR].orEmpty().filter { it.management }.forEach {
            add(ConfigViolation("roles.VISITOR", "visitors cannot receive the management permission $it"))
        }
        if (roles.containsKey(
                LandRole.OWNER,
            )
        ) {
            add(ConfigViolation("roles.OWNER", "the owner always has every permission and cannot be configured"))
        }
        if (rollback.batchSize >
            audit.batchSize * 10
        ) {
            add(ConfigViolation("rollback.batch-size", "is unreasonably large compared to audit.batch-size"))
        }
        if (sync.interval.isNegative || sync.interval.toMillis() < 250) add(ConfigViolation("sync.interval", "must be at least 250ms"))
        if (updateChecker.enabled &&
            updateChecker.project.isBlank()
        ) {
            add(ConfigViolation("update-checker.project", "must be set when the update checker is enabled"))
        }
    }

    companion object {
        fun defaultFlags(): Map<LandFlag, FlagRule> = mapOf(
            LandFlag.PVP to FlagRule(false, true),
            LandFlag.EXPLOSIONS to FlagRule(false, true),
            LandFlag.MOB_GRIEFING to FlagRule(false, true),
            LandFlag.FIRE_SPREAD to FlagRule(false, true),
            LandFlag.LIQUID_FLOW to FlagRule(true, true),
            LandFlag.HOPPERS to FlagRule(true, true),
            LandFlag.REDSTONE to FlagRule(true, true),
            LandFlag.MOB_SPAWNING to FlagRule(true, true),
            LandFlag.VISITOR_INTERACTIONS to FlagRule(false, true),
            LandFlag.CROP_TRAMPLE to FlagRule(false, true),
        )

        fun defaultRoles(): Map<LandRole, List<LandPermission>> = mapOf(
            LandRole.MANAGER to LandPermission.entries.toList(),
            LandRole.MEMBER to listOf(
                LandPermission.BUILD,
                LandPermission.BREAK,
                LandPermission.CONTAINER,
                LandPermission.REDSTONE,
                LandPermission.DOORS,
                LandPermission.INTERACT,
                LandPermission.ENTITIES,
            ),
            LandRole.VISITOR to emptyList(),
        )
    }
}

data class FlagRule(val default: Boolean = false, val editable: Boolean = true)

data class LimitSettings(
    @Comment("Lands a player may own without a landclaim.limit.lands.<n> permission. -1 = unlimited.")
    @Range(min = -1.0, max = 100000.0)
    val defaultLands: Int = 1,
    @Comment("Chunks a player may own without a landclaim.limit.chunks.<n> permission. -1 = unlimited.")
    @Range(min = -1.0, max = 10000000.0)
    val defaultChunks: Int = 16,
    @Comment("Use LuckPerms (if installed) to resolve limits of offline players, e.g. for /claim transfer.")
    val useLuckPermsForOfflinePlayers: Boolean = true,
)

data class WorldSettings(
    val default: WorldRules = WorldRules(),
    val overrides: Map<String, WorldRules> = mapOf("world_the_end" to WorldRules(claimingEnabled = false)),
)

data class WorldRules(
    val claimingEnabled: Boolean = true,
    @Comment("Chunks around the world spawn (radius in chunks) that cannot be claimed. 0 = none.")
    @Range(min = 0.0, max = 1000.0)
    val spawnProtectionChunks: Int = 0,
)

enum class MergeMemberPolicy {
    PRIMARY_ONLY,

    UNION,
}

data class ClaimSettings(
    @Comment("How members are carried over when lands merge. PRIMARY_ONLY or UNION.")
    val mergeMemberPolicy: MergeMemberPolicy = MergeMemberPolicy.PRIMARY_ONLY,
    @Comment("Time to confirm merges with differing settings, splits, transfers and deletions.")
    val confirmationTimeout: Duration = Duration.ofSeconds(30),
    @Range(min = 3.0, max = 64.0)
    val maxNameLength: Int = 32,
    @Comment("Name of new lands. {player} and {number} are replaced.")
    @NotBlank
    val defaultName: String = "{player}-{number}",
    @Comment("Mechanics (pistons, liquids, hoppers, ...) may cross between different lands of the same owner.")
    val trustSameOwner: Boolean = true,
) {
    val nameLimit: Int get() = maxNameLength
}

data class ProtectionSettings(
    @Comment("Players can kill monsters (Enemy entities) in foreign lands.")
    val allowMonsterDamage: Boolean = true,
    @Comment("Visitors may trade with villagers.")
    val allowVillagerTrading: Boolean = true,
    @Comment("Entity types the MOB_GRIEFING flag does not apply to (e.g. sheep eating grass, villagers farming).")
    val mobGriefingExempt: List<String> = listOf("SHEEP", "VILLAGER", "SNOW_GOLEM"),
    @Comment("Mechanics from unclaimed land may affect unclaimed land; from claims into wilderness is always allowed.")
    val protectWildernessFromClaims: Boolean = false,
    @Comment("Seconds between two 'not allowed' notices for the same player.")
    @Range(min = 0.0, max = 60.0)
    val denyMessageCooldownSeconds: Int = 2,
)

enum class AuditScope { CLAIMS_ONLY, EVERYWHERE }

data class AuditSettings(
    val enabled: Boolean = true,
    @Comment("CLAIMS_ONLY logs only changes inside lands, EVERYWHERE logs all changes.")
    val scope: AuditScope = AuditScope.CLAIMS_ONLY,
    val logBlocks: Boolean = true,
    val logExplosions: Boolean = true,
    val logContainers: Boolean = true,
    val logLiquids: Boolean = true,
    @Comment("Natural liquid flow produces many entries; bucket use is always logged when log-liquids is on.")
    val logLiquidFlow: Boolean = false,
    val logEntities: Boolean = true,
    @Comment("Blocks moved by pistons (also slime and honey contraptions).")
    val logPistons: Boolean = true,
    @Comment("Trees, mushrooms and other structures growing.")
    val logGrowth: Boolean = true,
    @Comment("Hopper transfers. Produces many entries; logged only, never rolled back.")
    val logHoppers: Boolean = false,
    @Comment("Days audit entries are kept.")
    @Range(min = 1.0, max = 3650.0)
    val retentionDays: Int = 30,
    val flushInterval: Duration = Duration.ofSeconds(3),
    @Range(min = 10.0, max = 10000.0)
    val batchSize: Int = 500,
    @Comment("Maximum entries waiting in memory when the database is unavailable. Older entries are dropped beyond it.")
    @Range(min = 1000.0, max = 2000000.0)
    val maxQueue: Int = 200000,
)

data class RollbackSettings(
    @Range(min = 100.0, max = 5000000.0)
    val maxEntries: Int = 200000,
    @Comment("Blocks changed per region task.")
    @Range(min = 10.0, max = 5000.0)
    val batchSize: Int = 250,
    @Range(min = 1.0, max = 200.0)
    val batchIntervalTicks: Int = 2,
    @Range(min = 1.0, max = 512.0)
    val maxRadius: Int = 128,
    val previewTimeout: Duration = Duration.ofMinutes(5),
    @Comment("Days finished rollback jobs (and their undo data) are kept.")
    @Range(min = 1.0, max = 3650.0)
    val jobRetentionDays: Int = 30,
    @Comment("Default time window when no t: parameter is given.")
    val defaultTime: Duration = Duration.ofDays(3),
)

data class AdminSettings(
    @Comment("Permission to bypass land protection.")
    val bypassPermission: String = "landclaim.admin.bypass",
    @Comment("Admins must enable bypass with /claim admin bypass. Otherwise the permission alone bypasses.")
    val bypassRequiresToggle: Boolean = true,
    @Comment("Permission to ignore land and chunk limits.")
    val limitBypassPermission: String = "landclaim.admin.limits",
    @Comment("Permission to manage members, flags and settings of every land.")
    val managePermission: String = "landclaim.admin.manage",
    @Comment("Permission to roll back and inspect anywhere.")
    val rollbackPermission: String = "landclaim.admin.rollback",
    @Comment("Permission to join while claims could not be loaded (lockdown).")
    val lockdownBypassPermission: String = "landclaim.admin.lockdown",
    @Comment(
        "If claims cannot be loaded on startup: keep the server in lockdown (no joins, no world changes) instead of running unprotected.",
    )
    val lockdownOnLoadFailure: Boolean = true,
)

enum class UpdateSource { MODRINTH, GITHUB, HANGAR }

data class UpdateCheckerSettings(
    val enabled: Boolean = true,
    val source: UpdateSource = UpdateSource.GITHUB,
    @Comment("Modrinth project id/slug, GitHub owner/repository or Hangar project.")
    val project: String = "QuadrixYT18/LandClaim",
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val interval: Duration = Duration.ofHours(6),
    @Comment("Tell players with landclaim.admin.update about new versions when they join.")
    val notifyAdmins: Boolean = true,
)

data class SyncSettings(
    @Comment("Poll land changes made by other servers. Not needed for a single server.")
    val enabled: Boolean = false,
    @Comment("Unique name of this server. Rollback jobs only resume on the server that created them.")
    @Pattern("[A-Za-z0-9_-]{1,64}")
    val serverId: String = "default",
    val interval: Duration = Duration.ofSeconds(2),
    @Comment("How long change notices are kept for servers that were offline.")
    val retention: Duration = Duration.ofDays(1),
)

data class TeleportSettings(
    @Comment("Seconds to stand still before /claim home and /claim visit teleport. 0 = instant.")
    val warmup: Duration = Duration.ofSeconds(3),
    @Comment("Minimum time between two land teleports of one player.")
    val cooldown: Duration = Duration.ofSeconds(10),
    @Comment("Permission to teleport without warmup and cooldown.")
    val bypassPermission: String = "landclaim.teleport.bypass",
)

data class BulkClaimSettings(
    @Comment("Largest radius for /claim radius (1 = 3x3 chunks, 2 = 5x5, ...).")
    @Range(min = 1.0, max = 10.0)
    val maxRadius: Int = 3,
)

data class InactivitySettings(
    val enabled: Boolean = true,
    @Comment("Days without login after which a land is released.")
    @Range(min = 7.0, max = 3650.0)
    val days: Int = 30,
    @Comment("A land stays as long as its owner or any member was online within that time.")
    val countMembers: Boolean = true,
    @Comment("Owners with this permission never lose their lands (checked through LuckPerms for offline players).")
    val exemptPermission: String = "landclaim.inactivity.exempt",
    val checkInterval: Duration = Duration.ofHours(6),
)

data class BlueMapSettings(
    val enabled: Boolean = true,
    @Comment("Name of the layer in the BlueMap menu.")
    @NotBlank
    val label: String = "Lands",
    val hiddenByDefault: Boolean = false,
    @Comment("Height the areas are drawn at.")
    @Range(min = -64.0, max = 320.0)
    val height: Int = 64,
    @Comment("Give every owner its own colour; otherwise 'color' is used for all lands.")
    val colorByOwner: Boolean = true,
    @Pattern("#[0-9a-fA-F]{6}")
    val color: String = "#3fb950",
    @Range(min = 0.0, max = 1.0)
    val fillOpacity: Double = 0.25,
    val showMembers: Boolean = true,
    val updateInterval: Duration = Duration.ofSeconds(5),
)

data class VisualizationSettings(
    @Comment("How long /claim map shows the borders.")
    val duration: Duration = Duration.ofSeconds(60),
    @Comment("Lands with a chunk within this many chunks of the player are outlined completely.")
    @Range(min = 1.0, max = 8.0)
    val radiusChunks: Int = 4,
    @Comment("Ticks between two animation frames. Lower is smoother but sends more particles.")
    @Range(min = 2.0, max = 40.0)
    val periodTicks: Int = 4,
    @Comment("Mark claimed chunks with a sparse dot grid on the ground, so unclaimed holes inside a land stand out.")
    val fillClaimedArea: Boolean = true,
    @Comment("Show the borders briefly after /claim and /unclaim.")
    val showAfterClaim: Boolean = true,
    val afterClaimDuration: Duration = Duration.ofSeconds(10),
)

data class DebugSettings(
    val enabled: Boolean = false,
    val logDenials: Boolean = false,
    val logMutations: Boolean = false,
)
