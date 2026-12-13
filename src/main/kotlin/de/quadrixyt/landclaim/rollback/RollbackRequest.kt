package de.quadrixyt.landclaim.rollback

import java.time.Instant
import java.util.UUID

data class RollbackRequest(
    val actor: UUID?,
    val actorName: String?,
    val since: Instant,
    val world: UUID?,
    val centerX: Int = 0,
    val centerY: Int = 0,
    val centerZ: Int = 0,
    val radius: Int? = null,
    val land: UUID? = null,
    val landName: String? = null,
    val includeConflicts: Boolean = false,
) {
    fun describe(): String = buildList {
        actorName?.let { add("p:$it") }
        landName?.let { add("land:$it") }
        radius?.let { add("r:$it@$centerX,$centerY,$centerZ") }
        add("since:$since")
        if (includeConflicts) add("force")
    }.joinToString(" ")
}
