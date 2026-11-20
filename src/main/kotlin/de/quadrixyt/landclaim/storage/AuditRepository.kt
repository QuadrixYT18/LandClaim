package de.quadrixyt.landclaim.storage

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditEntry
import de.quadrixyt.landclaim.audit.AuditRecord
import de.quadrixyt.landclaim.audit.Restorability
import de.quadrixyt.qavlen.storage.Database
import de.quadrixyt.qavlen.storage.SqlSession
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** Filter for audit queries. Coordinates are block coordinates and inclusive. */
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

class AuditRepository(private val database: Database) {
    fun insert(session: SqlSession, records: List<AuditRecord>) {
        if (records.isEmpty()) return
        session.batch(
            "INSERT INTO lc_audit (created_at, actor, actor_name, action, world, x, y, z, land_id, before_data, after_data, " +
                "item_data, amount, restorability, details, before_tile) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            records.map { record ->
                listOf(
                    record.time.toEpochMilli(),
                    record.actor?.toString(),
                    record.actorName.take(64),
                    record.action.name,
                    record.world?.toString(),
                    record.x,
                    record.y,
                    record.z,
                    record.landId?.toString(),
                    record.before,
                    record.after,
                    record.item,
                    record.amount,
                    record.restorability.name,
                    record.details?.take(1024),
                    record.beforeTile,
                )
            },
        )
    }

    fun insert(records: List<AuditRecord>) {
        database.transaction { insert(it, records) }
    }

    fun query(filter: AuditQuery): List<AuditEntry> = query(database, filter)

    fun query(session: SqlSession, filter: AuditQuery): List<AuditEntry> {
        val conditions = ArrayList<String>()
        val parameters = ArrayList<Any?>()
        fun condition(sql: String, value: Any?) {
            if (value != null) {
                conditions += sql
                parameters += value
            }
        }
        condition("created_at >= ?", filter.since?.toEpochMilli())
        condition("created_at <= ?", filter.until?.toEpochMilli())
        condition("actor = ?", filter.actor?.toString())
        condition("world = ?", filter.world?.toString())
        condition("x >= ?", filter.minX)
        condition("x <= ?", filter.maxX)
        condition("y >= ?", filter.minY)
        condition("y <= ?", filter.maxY)
        condition("z >= ?", filter.minZ)
        condition("z <= ?", filter.maxZ)
        condition("land_id = ?", filter.land?.toString())
        if (filter.actions.isNotEmpty()) {
            conditions += "action IN (${filter.actions.joinToString(", ") { "?" }})"
            parameters.addAll(filter.actions.map { it.name })
        }
        if (filter.onlyActive) conditions += "rolled_back_by IS NULL"
        val where = if (conditions.isEmpty()) "" else "WHERE " + conditions.joinToString(" AND ")
        val order = if (filter.newestFirst) "DESC" else "ASC"
        parameters += filter.limit
        parameters += filter.offset
        return session.query("SELECT * FROM lc_audit $where ORDER BY id $order LIMIT ? OFFSET ?", ::entry, *parameters.toTypedArray())
    }

    fun purge(before: Instant): Int = database.update("DELETE FROM lc_audit WHERE created_at < ? LIMIT 50000", before.toEpochMilli())

    companion object {
        fun entry(row: ResultSet): AuditEntry = AuditEntry(
            id = row.getLong("id"),
            record = AuditRecord(
                time = Instant.ofEpochMilli(row.getLong("created_at")),
                actor = row.uuidOrNull("actor"),
                actorName = row.getString("actor_name"),
                action = row.enumOrNull<AuditAction>("action") ?: AuditAction.ROLLBACK,
                world = row.uuidOrNull("world"),
                x = row.getInt("x"),
                y = row.getInt("y"),
                z = row.getInt("z"),
                landId = row.uuidOrNull("land_id"),
                before = row.getString("before_data"),
                after = row.getString("after_data"),
                item = row.getString("item_data"),
                amount = row.getInt("amount"),
                restorability = row.enumOrNull<Restorability>("restorability") ?: Restorability.NONE,
                details = row.getString("details"),
                beforeTile = row.getString("before_tile"),
            ),
            rolledBackBy = row.longOrNull("rolled_back_by"),
        )
    }
}
