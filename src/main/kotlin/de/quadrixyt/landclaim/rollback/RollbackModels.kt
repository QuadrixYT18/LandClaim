package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.storage.RollbackRow
import java.time.Instant
import java.util.UUID

/** What should be rolled back. At least one of [actor], [land] or [radius] restricts the scope. */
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
    /** Also restore positions that were changed later by someone else (the current state is still checked). */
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

/** A computed rollback that waits for confirmation. */
data class RollbackPlan(
    val request: RollbackRequest,
    val rows: List<RollbackRow>,
    val blockPositions: Int,
    val containerChanges: Int,
    val entityChanges: Int,
    val partial: Int,
    val conflicts: Int,
    val notRestorable: Int,
    val truncated: Boolean,
    val chunks: Int,
    val createdAt: Instant,
    /** Set for undo plans. */
    val undoOf: Long? = null,
)
