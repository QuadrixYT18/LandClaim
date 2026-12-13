package de.quadrixyt.landclaim.config

data class DebugSettings(
    val enabled: Boolean = false,
    val logDenials: Boolean = false,
    val logMutations: Boolean = false,
)
