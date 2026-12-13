package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range

data class WorldRules(
    val claimingEnabled: Boolean = true,
    @Comment("Chunks around the world spawn (radius in chunks) that cannot be claimed. 0 = none.")
    @Range(min = 0.0, max = 1000.0)
    val spawnProtectionChunks: Int = 0,
)
