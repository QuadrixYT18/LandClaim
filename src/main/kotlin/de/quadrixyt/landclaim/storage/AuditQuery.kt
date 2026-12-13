package de.quadrixyt.landclaim.storage

import de.quadrixyt.landclaim.audit.AuditAction
import java.time.Instant
import java.util.UUID

data class AuditQuery(
    val since: Instant? = null,
    val until: Instant? = null,
    val actor: UUID? = null,
    val world: UUID? = null,
    val minX: Int? = null,
    val maxX: Int? = null,
    val minY: Int? = null,
    val maxY: Int? = null,
    val minZ: Int? = null,
    val maxZ: Int? = null,
    val land: UUID? = null,
    val actions: Set<AuditAction> = emptySet(),
    val onlyActive: Boolean = false,
    val limit: Int = 100,
    val offset: Int = 0,
    val newestFirst: Boolean = true,
)
