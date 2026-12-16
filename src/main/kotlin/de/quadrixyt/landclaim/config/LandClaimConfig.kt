package de.quadrixyt.landclaim.config

import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.landclaim.land.LandPermission
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.qavlen.config.ConfigViolation
import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Configuration
import de.quadrixyt.qavlen.serialization.Pattern
import de.quadrixyt.qavlen.storage.DatabaseSettings
import de.quadrixyt.qavlen.storage.DatabaseType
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
    @Comment("Auto claim and radius claim in /claim menu.")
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
        if (rollback.batchSize > audit.batchSize * 10) {
            add(ConfigViolation("rollback.batch-size", "is unreasonably large compared to audit.batch-size"))
        }
        if (sync.interval.isNegative || sync.interval.toMillis() < 250) add(ConfigViolation("sync.interval", "must be at least 250ms"))
        if (updateChecker.enabled && updateChecker.project.isBlank()) {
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
