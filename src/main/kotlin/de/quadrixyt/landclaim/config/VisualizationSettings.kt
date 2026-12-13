package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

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
