package de.quadrixyt.landclaim.audit

import java.time.Instant
import java.util.UUID

data class AuditRecord(
    val time: Instant,
    val actor: UUID?,
    val actorName: String,
    val action: AuditAction,
    val world: UUID?,
    val x: Int = 0,
    val y: Int = 0,
    val z: Int = 0,
    val landId: UUID? = null,
    val before: String? = null,
    val after: String? = null,
    val item: String? = null,
    val amount: Int = 0,
    val restorability: Restorability = action.restorability,
    val details: String? = null,
    val beforeTile: String? = null,
)
