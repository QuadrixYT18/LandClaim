package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range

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
