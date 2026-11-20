package de.quadrixyt.landclaim.storage

import de.quadrixyt.qavlen.storage.Database
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

enum class JobKind { ROLLBACK, UNDO }

enum class JobStatus { RUNNING, COMPLETED, FAILED, CANCELLED }

enum class EntryState { PENDING, APPLIED, SKIPPED, FAILED, UNDONE }

/** What a rollback row changes. */
enum class RowKind {
    BLOCK,
    CONTAINER,

    /** Spawns the entity stored in `target` (snapshot); `previous` receives the new entity UUID. */
    ENTITY_SPAWN,

    /** Removes the entity with the UUID in `target`; `previous` receives its snapshot. */
    ENTITY_REMOVE,
    ;

    fun inverse(): RowKind = when (this) {
        ENTITY_SPAWN -> ENTITY_REMOVE
        ENTITY_REMOVE -> ENTITY_SPAWN
        else -> this
    }
}

/** How a container row is reverted. */
enum class ContainerMode {
    /** Items that were put into the container are taken out again. */
    TAKE_OUT,

    /** Items that were taken out are confiscated from the actor and put back. */
    PUT_BACK,

    /** Undo of TAKE_OUT: the removed items are put back into the container. */
    RESTORE_INTO,

    /** Undo of PUT_BACK: the items are taken out of the container and returned to the actor. */
    RETURN_TO_ACTOR,
    ;

    fun inverse(): ContainerMode = when (this) {
        TAKE_OUT -> RESTORE_INTO
        PUT_BACK -> RETURN_TO_ACTOR
        RESTORE_INTO -> TAKE_OUT
        RETURN_TO_ACTOR -> PUT_BACK
    }
}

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

/** One planned change of a rollback job. */
data class RollbackRow(
    val jobId: Long,
    val auditId: Long,
    val state: EntryState,
    val world: UUID,
    val x: Int,
    val y: Int,
    val z: Int,
    /** Block data to restore. */
    val target: String?,
    /** Block data the position must currently have; otherwise the row is a conflict. */
    val expected: String?,
    /** Block data found before the rollback changed it, used by undo. */
    val previous: String?,
    val item: String?,
    val amount: Int,
    val containerMode: ContainerMode?,
    val actor: UUID?,
    val reason: String? = null,
    val kind: RowKind = if (containerMode != null) RowKind.CONTAINER else RowKind.BLOCK,
    /** Block-entity data to restore together with [target]. */
    val targetTile: String? = null,
    /** Block-entity data found before the rollback, used by undo. */
    val previousTile: String? = null,
) {
    val isContainer: Boolean get() = kind == RowKind.CONTAINER

    val isEntity: Boolean get() = kind == RowKind.ENTITY_SPAWN || kind == RowKind.ENTITY_REMOVE

    val isBlock: Boolean get() = kind == RowKind.BLOCK
}

class RollbackRepository(private val database: Database, private val serverId: String) {
    /**
     * Creates a job and reserves its audit entries (or, for an undo, the rows of the job it undoes) in one
     * transaction, so the same entries can never be part of two running jobs.
     */
    fun create(
        kind: JobKind,
        creator: UUID?,
        creatorName: String,
        parameters: String,
        undoOf: Long?,
        rows: List<RollbackRow>,
    ): Long = database.transaction { session ->
        val id = session.insert(
            "INSERT INTO lc_rollback_jobs (kind, status, created_at, creator, creator_name, parameters, undo_of, total, server_id) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            kind.name, JobStatus.RUNNING.name, System.currentTimeMillis(), creator?.toString(), creatorName.take(64),
            parameters.take(1024), undoOf, rows.size, serverId,
        ) ?: error("No job id generated")
        rows.chunked(1000).forEach { chunk ->
            session.batch(
                "INSERT INTO lc_rollback_entries (job_id, audit_id, state, world, x, y, z, target_data, expected_data, previous_data, " +
                    "item_data, amount, container_mode, kind, target_tile) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                chunk.map {
                    listOf(
                        id, it.auditId, EntryState.PENDING.name, it.world.toString(), it.x, it.y, it.z, it.target, it.expected,
                        it.previous, it.item, it.amount, it.containerMode?.name, it.kind.name, it.targetTile,
                    )
                },
            )
            if (kind == JobKind.ROLLBACK) {
                val reserved = session.batch(
                    "UPDATE lc_audit SET rolled_back_by = ? WHERE id = ? AND rolled_back_by IS NULL",
                    chunk.map { listOf(id, it.auditId) },
                )
                if (reserved.any { it == 0 }) throw ConcurrentLandModificationException("Some entries are already part of another rollback")
            }
        }
        id
    }

    /**
     * Pending rows ordered by position, so all rows of one block position are processed together. When the limit cuts
     * a position, its rows are left for the next call (unless the whole result is that single position).
     */
    fun pending(jobId: Long, limit: Int): List<RollbackRow> {
        val rows = database.query(
            "SELECT e.*, a.actor FROM lc_rollback_entries e LEFT JOIN lc_audit a ON a.id = e.audit_id " +
                "WHERE e.job_id = ? AND e.state = ? ORDER BY e.world, e.x, e.z, e.y, e.audit_id LIMIT ?",
            ::row, jobId, EntryState.PENDING.name, limit,
        )
        if (rows.size < limit) return rows
        val last = rows.last()
        val trimmed = rows.dropLastWhile { it.world == last.world && it.x == last.x && it.y == last.y && it.z == last.z }
        if (trimmed.isNotEmpty()) return trimmed
        return database.query(
            "SELECT e.*, a.actor FROM lc_rollback_entries e LEFT JOIN lc_audit a ON a.id = e.audit_id " +
                "WHERE e.job_id = ? AND e.state = ? AND e.world = ? AND e.x = ? AND e.y = ? AND e.z = ? ORDER BY e.audit_id",
            ::row, jobId, EntryState.PENDING.name, last.world.toString(), last.x, last.y, last.z,
        )
    }

    /** Marks every pending row of a cancelled job as skipped and releases its audit entries. */
    fun cancelPending(job: RollbackJob): Int = database.transaction { session ->
        if (job.kind == JobKind.ROLLBACK) {
            session.update(
                "UPDATE lc_audit a JOIN lc_rollback_entries e ON e.audit_id = a.id SET a.rolled_back_by = NULL " +
                    "WHERE e.job_id = ? AND e.state = ? AND a.rolled_back_by = ?",
                job.id, EntryState.PENDING.name, job.id,
            )
        }
        val skipped = session.update(
            "UPDATE lc_rollback_entries SET state = ?, reason = ? WHERE job_id = ? AND state = ?",
            EntryState.SKIPPED.name, "CANCELLED", job.id, EntryState.PENDING.name,
        )
        session.update("UPDATE lc_rollback_jobs SET skipped = skipped + ? WHERE id = ?", skipped, job.id)
        skipped
    }

    fun rows(jobId: Long, state: EntryState): List<RollbackRow> = database.query(
        "SELECT e.*, a.actor FROM lc_rollback_entries e LEFT JOIN lc_audit a ON a.id = e.audit_id " +
            "WHERE e.job_id = ? AND e.state = ? ORDER BY e.audit_id ASC",
        ::row, jobId, state.name,
    )

    /** Stores the results of one batch and updates the job counters in one transaction. */
    fun complete(job: RollbackJob, results: List<RollbackRow>) {
        if (results.isEmpty()) return
        database.transaction { session ->
            session.batch(
                "UPDATE lc_rollback_entries SET state = ?, previous_data = ?, previous_tile = ?, amount = ?, reason = ? WHERE job_id = ? AND audit_id = ?",
                results.map { listOf(it.state.name, it.previous, it.previousTile, it.amount, it.reason?.take(64), job.id, it.auditId) },
            )
            val released = results.filter { it.state != EntryState.APPLIED }
            if (job.kind == JobKind.ROLLBACK && released.isNotEmpty()) {
                // Entries that were not rolled back stay available for later rollbacks.
                session.batch("UPDATE lc_audit SET rolled_back_by = NULL WHERE id = ? AND rolled_back_by = ?", released.map { listOf(it.auditId, job.id) })
            }
            val undone = results.filter { it.state == EntryState.APPLIED }
            if (job.kind == JobKind.UNDO && job.undoOf != null && undone.isNotEmpty()) {
                session.batch(
                    "UPDATE lc_rollback_entries SET state = ? WHERE job_id = ? AND audit_id = ?",
                    undone.map { listOf(EntryState.UNDONE.name, job.undoOf, it.auditId) },
                )
                session.batch("UPDATE lc_audit SET rolled_back_by = NULL WHERE id = ? AND rolled_back_by = ?", undone.map { listOf(it.auditId, job.undoOf) })
            }
            session.update(
                "UPDATE lc_rollback_jobs SET applied = applied + ?, skipped = skipped + ?, failed = failed + ? WHERE id = ?",
                results.count { it.state == EntryState.APPLIED },
                results.count { it.state == EntryState.SKIPPED },
                results.count { it.state == EntryState.FAILED },
                job.id,
            )
        }
    }

    fun finish(jobId: Long, status: JobStatus, error: String?) {
        database.update(
            "UPDATE lc_rollback_jobs SET status = ?, finished_at = ?, error = ? WHERE id = ?",
            status.name, System.currentTimeMillis(), error?.take(1024), jobId,
        )
    }

    fun job(id: Long): RollbackJob? = database.queryFirst("SELECT * FROM lc_rollback_jobs WHERE id = ?", ::job, id)

    /** Running jobs of this server; jobs of other servers sharing the database belong to their worlds. */
    fun running(): List<RollbackJob> =
        database.query("SELECT * FROM lc_rollback_jobs WHERE status = ? AND server_id = ? ORDER BY id", ::job, JobStatus.RUNNING.name, serverId)

    fun recent(limit: Int): List<RollbackJob> = database.query("SELECT * FROM lc_rollback_jobs ORDER BY id DESC LIMIT ?", ::job, limit)

    fun hasUndo(jobId: Long): Boolean =
        database.queryFirst("SELECT id FROM lc_rollback_jobs WHERE undo_of = ? AND status <> ? LIMIT 1", { it.getLong(1) }, jobId, JobStatus.FAILED.name) != null

    /** Removes finished jobs and their rows. Reservations in the audit log of purged jobs are kept as rolled back. */
    fun purge(before: Instant): Int = database.update(
        "DELETE FROM lc_rollback_jobs WHERE status <> ? AND created_at < ? LIMIT 1000",
        JobStatus.RUNNING.name, before.toEpochMilli(),
    )

    companion object {
        fun job(row: ResultSet): RollbackJob = RollbackJob(
            id = row.getLong("id"),
            kind = row.enumOrNull<JobKind>("kind") ?: JobKind.ROLLBACK,
            status = row.enumOrNull<JobStatus>("status") ?: JobStatus.FAILED,
            createdAt = Instant.ofEpochMilli(row.getLong("created_at")),
            finishedAt = row.longOrNull("finished_at")?.let(Instant::ofEpochMilli),
            creator = row.uuidOrNull("creator"),
            creatorName = row.getString("creator_name"),
            parameters = row.getString("parameters"),
            undoOf = row.longOrNull("undo_of"),
            total = row.getInt("total"),
            applied = row.getInt("applied"),
            skipped = row.getInt("skipped"),
            failed = row.getInt("failed"),
            error = row.getString("error"),
        )

        fun row(row: ResultSet): RollbackRow = RollbackRow(
            jobId = row.getLong("job_id"),
            auditId = row.getLong("audit_id"),
            state = row.enumOrNull<EntryState>("state") ?: EntryState.FAILED,
            world = row.uuid("world"),
            x = row.getInt("x"),
            y = row.getInt("y"),
            z = row.getInt("z"),
            target = row.getString("target_data"),
            expected = row.getString("expected_data"),
            previous = row.getString("previous_data"),
            item = row.getString("item_data"),
            amount = row.getInt("amount"),
            containerMode = row.enumOrNull<ContainerMode>("container_mode"),
            actor = row.uuidOrNull("actor"),
            reason = row.getString("reason"),
            kind = row.enumOrNull<RowKind>("kind") ?: RowKind.BLOCK,
            targetTile = row.getString("target_tile"),
            previousTile = row.getString("previous_tile"),
        )
    }
}
