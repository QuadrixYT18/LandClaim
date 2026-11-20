package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.Restorability
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.storage.AuditQuery
import de.quadrixyt.landclaim.storage.AuditRepository
import de.quadrixyt.landclaim.storage.ContainerMode
import de.quadrixyt.landclaim.storage.EntryState
import de.quadrixyt.landclaim.storage.RollbackJob
import de.quadrixyt.landclaim.storage.RollbackRepository
import de.quadrixyt.landclaim.storage.RollbackRow
import de.quadrixyt.landclaim.storage.RowKind
import java.time.Instant

/**
 * Turns a [RollbackRequest] into a [RollbackPlan]: loads the matching audit entries, separates restorable from
 * log-only actions, removes conflicting positions and prepares the rows for the executor. Blocking; runs on an
 * asynchronous thread.
 */
class RollbackPlanner(
    private val audit: AuditRepository,
    private val jobs: RollbackRepository,
    private val conflicts: RollbackConflictDetector,
    private val config: () -> LandClaimConfig,
) {
    fun plan(request: RollbackRequest): RollbackPlan {
        val max = config().rollback.maxEntries
        val radius = request.radius
        val query = AuditQuery(
            since = request.since,
            actor = request.actor,
            world = request.world,
            minX = radius?.let { request.centerX - it },
            maxX = radius?.let { request.centerX + it },
            minY = radius?.let { request.centerY - it },
            maxY = radius?.let { request.centerY + it },
            minZ = radius?.let { request.centerZ - it },
            maxZ = radius?.let { request.centerZ + it },
            land = request.land,
            actions = AuditAction.ROLLBACKABLE,
            onlyActive = true,
            limit = max + 1,
            newestFirst = true,
        )
        val found = audit.query(query)
        val truncated = found.size > max
        val entries = found.take(max).reversed()
        val (restorable, logOnly) = entries.partition { entry ->
            val record = entry.record
            record.restorability != Restorability.NONE && when {
                record.action == AuditAction.ENTITY_PLACE -> record.after != null
                record.action.entityChange -> record.before != null
                else -> true
            }
        }
        val conflicting = conflicts.laterChanges(restorable)

        val rows = ArrayList<RollbackRow>(restorable.size)
        var conflictCount = 0
        for (entry in restorable) {
            val record = entry.record
            val world = record.world ?: continue
            val position = RollbackConflictDetector.Position(world, record.x, record.y, record.z)
            if (record.action.blockChange && position in conflicting) {
                conflictCount++
                if (!request.includeConflicts) continue
            }
            val kind = when {
                record.action.blockChange -> RowKind.BLOCK
                record.action.containerChange -> RowKind.CONTAINER
                record.action == AuditAction.ENTITY_PLACE -> RowKind.ENTITY_REMOVE
                else -> RowKind.ENTITY_SPAWN
            }
            rows += RollbackRow(
                jobId = 0,
                auditId = entry.id,
                state = EntryState.PENDING,
                world = world,
                x = record.x,
                y = record.y,
                z = record.z,
                kind = kind,
                targetTile = if (kind == RowKind.BLOCK) record.beforeTile else null,
                target = when (kind) {
                    RowKind.BLOCK, RowKind.ENTITY_SPAWN -> record.before
                    RowKind.ENTITY_REMOVE -> record.after
                    RowKind.CONTAINER -> null
                },
                expected = if (kind == RowKind.BLOCK) record.after else null,
                previous = null,
                item = record.item,
                amount = record.amount,
                containerMode = when (record.action) {
                    AuditAction.CONTAINER_ADD -> ContainerMode.TAKE_OUT
                    AuditAction.CONTAINER_REMOVE -> ContainerMode.PUT_BACK
                    else -> null
                },
                actor = record.actor,
            )
        }
        return summarize(request, rows, restorable.count { it.record.restorability == Restorability.PARTIAL }, conflictCount, logOnly.size, truncated, null)
    }

    /** Plans the undo of a finished rollback from the rows it applied. */
    fun planUndo(job: RollbackJob, request: RollbackRequest): RollbackPlan {
        val applied = jobs.rows(job.id, EntryState.APPLIED)
        val rows = applied.map { row ->
            row.copy(
                jobId = 0,
                state = EntryState.PENDING,
                kind = row.kind.inverse(),
                target = if (row.isContainer) null else row.previous,
                targetTile = if (row.isBlock) row.previousTile else null,
                expected = if (row.isBlock) row.target else null,
                previous = null,
                previousTile = null,
                containerMode = row.containerMode?.inverse(),
            )
        }
        return summarize(request, rows, 0, 0, 0, false, job.id)
    }

    private fun summarize(
        request: RollbackRequest,
        rows: List<RollbackRow>,
        partial: Int,
        conflicts: Int,
        notRestorable: Int,
        truncated: Boolean,
        undoOf: Long?,
    ): RollbackPlan = RollbackPlan(
        request = request,
        rows = rows,
        blockPositions = rows.filter { it.isBlock }.map { listOf(it.world, it.x, it.y, it.z) }.toSet().size,
        containerChanges = rows.count { it.isContainer },
        entityChanges = rows.count { it.isEntity },
        partial = partial,
        conflicts = conflicts,
        notRestorable = notRestorable,
        truncated = truncated,
        chunks = rows.map { Triple(it.world, it.x shr 4, it.z shr 4) }.toSet().size,
        createdAt = Instant.now(),
        undoOf = undoOf,
    )
}
