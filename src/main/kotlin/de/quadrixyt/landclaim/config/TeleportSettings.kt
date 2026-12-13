package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import java.time.Duration

data class TeleportSettings(
    @Comment("Seconds to stand still before /claim home and /claim visit teleport. 0 = instant.")
    val warmup: Duration = Duration.ofSeconds(3),
    @Comment("Minimum time between two land teleports of one player.")
    val cooldown: Duration = Duration.ofSeconds(10),
    @Comment("Permission to teleport without warmup and cooldown.")
    val bypassPermission: String = "landclaim.teleport.bypass",
)
