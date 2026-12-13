package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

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
