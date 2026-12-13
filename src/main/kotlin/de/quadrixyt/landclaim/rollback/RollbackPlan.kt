package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.storage.RollbackRow
import java.time.Instant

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
    val undoOf: Long? = null,
)
