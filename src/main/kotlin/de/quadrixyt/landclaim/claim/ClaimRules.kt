package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.land.ChunkKey
import org.bukkit.entity.Player

class ClaimRules(private val config: () -> LandClaimConfig) {
    fun check(player: Player, chunk: ChunkKey): String? {
        val rules = config().worldRules(player.world.name)
        if (!rules.claimingEnabled) return "claim.world-disabled"
        if (rules.spawnProtectionChunks > 0) {
            val spawn = player.world.spawnLocation
            if (kotlin.math.abs((spawn.blockX shr 4) - chunk.x) <= rules.spawnProtectionChunks &&
                kotlin.math.abs((spawn.blockZ shr 4) - chunk.z) <= rules.spawnProtectionChunks
            ) {
                return "claim.spawn-protected"
            }
        }
        return null
    }
}
