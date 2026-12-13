package de.quadrixyt.landclaim.storage

import java.time.Instant
import java.util.UUID

data class RollbackJob(
    val id: Long,
    val kind: JobKind,
    val status: JobStatus,
    val createdAt: Instant,
    val finishedAt: Instant?,
    val creator: UUID?,
    val creatorName: String,
    val parameters: String,
    val undoOf: Long?,
    val total: Int,
    val applied: Int,
    val skipped: Int,
    val failed: Int,
    val error: String?,
)
