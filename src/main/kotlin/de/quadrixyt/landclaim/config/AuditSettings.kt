package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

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
