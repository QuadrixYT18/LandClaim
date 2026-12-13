package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range

data class BulkClaimSettings(
    @Comment("Largest radius for /claim radius (1 = 3x3 chunks, 2 = 5x5, ...).")
    @Range(min = 1.0, max = 10.0)
    val maxRadius: Int = 3,
)
