package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range

data class LimitSettings(
    @Comment("Lands a player may own without a landclaim.limit.lands.<n> permission. -1 = unlimited.")
    @Range(min = -1.0, max = 100000.0)
    val defaultLands: Int = 1,
    @Comment("Chunks a player may own without a landclaim.limit.chunks.<n> permission. -1 = unlimited.")
    @Range(min = -1.0, max = 10000000.0)
    val defaultChunks: Int = 16,
    @Comment("Use LuckPerms (if installed) to resolve limits of offline players, e.g. for /claim transfer.")
    val useLuckPermsForOfflinePlayers: Boolean = true,
)
