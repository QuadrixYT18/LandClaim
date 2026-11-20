package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditEntry
import de.quadrixyt.qavlen.storage.Database
import java.util.UUID

/**
 * Detects legitimate changes that happened after the entries to be rolled back. A position that was changed later
 * by an action outside the plan is a conflict: rolling it back would silently overwrite that change.
 *
 * Executors additionally compare the live block with the state the newest planned entry left behind, so changes
 * that were never logged (pistons, growth, decay) are also detected right before writing.
 */
class RollbackConflictDetector(private val database: Database) {
    data class Position(val world: UUID, val x: Int, val y: Int, val z: Int)

    /** Positions of [planned] that have later, not rolled back block changes outside the plan. Blocking. */
    fun laterChanges(planned: List<AuditEntry>): Set<Position> {
        val blockEntries = planned.filter { it.record.action.blockChange && it.record.world != null }
        if (blockEntries.isEmpty()) return emptySet()
        val plannedIds = planned.mapTo(HashSet()) { it.id }
        val newestByPosition = HashMap<Position, Long>()
        blockEntries.forEach { entry ->
            val position = Position(entry.record.world!!, entry.record.x, entry.record.y, entry.record.z)
            newestByPosition.merge(position, entry.id, ::maxOf)
        }
        val conflicts = HashSet<Position>()
        val actions = AuditAction.BLOCK_ACTIONS.map { it.name }
        newestByPosition.keys.groupBy { Triple(it.world, it.x shr 4, it.z shr 4) }.forEach { (chunk, positions) ->
            val minId = positions.minOf { newestByPosition.getValue(it) }
            val later = database.query(
                "SELECT id, x, y, z FROM lc_audit WHERE world = ? AND x BETWEEN ? AND ? AND z BETWEEN ? AND ? AND id > ? " +
                    "AND rolled_back_by IS NULL AND action IN (${actions.joinToString(", ") { "?" }})",
                { row -> row.getLong("id") to Position(chunk.first, row.getInt("x"), row.getInt("y"), row.getInt("z")) },
                chunk.first.toString(), chunk.second shl 4, (chunk.second shl 4) + 15, chunk.third shl 4, (chunk.third shl 4) + 15, minId,
                *actions.toTypedArray(),
            )
            for ((id, position) in later) {
                val newestPlanned = newestByPosition[position] ?: continue
                if (id > newestPlanned && id !in plannedIds) conflicts += position
            }
        }
        return conflicts
    }

}
