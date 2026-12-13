package de.quadrixyt.landclaim.config

data class WorldSettings(
    val default: WorldRules = WorldRules(),
    val overrides: Map<String, WorldRules> = mapOf("world_the_end" to WorldRules(claimingEnabled = false)),
)
