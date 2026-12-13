package de.quadrixyt.landclaim.storage

import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandChangeSet
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandHome
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.qavlen.storage.Database
import de.quadrixyt.qavlen.storage.SqlSession
import java.time.Instant
import java.util.UUID
import java.util.logging.Logger

/** Thrown when the database does not match the state a change set expected; the transaction is rolled back. */
class ConcurrentLandModificationException(message: String) : RuntimeException(message)

/** Loads and writes lands. Every write runs inside the caller's transaction. */
class LandRepository(private val database: Database, private val logger: Logger) {
    /** Loads every land with all of its data. Blocking; only called on startup or from the mutation thread. */
    fun loadAll(): List<Land> = database.transaction { load(it, null) }

    /** Loads the given lands; ids without a stored land are missing from the result. */
    fun load(ids: Collection<UUID>): List<Land> = if (ids.isEmpty()) emptyList() else database.transaction { load(it, ids) }

    /** Highest change notice id, the starting point for multi-server synchronisation. */
    fun latestSyncId(): Long = database.queryFirst("SELECT COALESCE(MAX(id), 0) FROM lc_sync_log", { it.getLong(1) }) ?: 0

    /** Change notices of other servers after [after]: notice id to land id. */
    fun syncNotices(after: Long, serverId: String): List<Pair<Long, UUID>> = database.query(
        "SELECT id, land_id FROM lc_sync_log WHERE id > ? AND server_id <> ? ORDER BY id LIMIT 5000",
        { it.getLong("id") to it.uuid("land_id") },
        after, serverId,
    )

    fun purgeSyncLog(before: Long): Int = database.update("DELETE FROM lc_sync_log WHERE created_at < ? LIMIT 10000", before)

    private fun load(session: SqlSession, ids: Collection<UUID>?): List<Land> {
        val filter = ids?.joinToString(", ", " WHERE land_id IN (", ")") { "?" } ?: ""
        val landFilter = ids?.joinToString(", ", " WHERE id IN (", ")") { "?" } ?: ""
        val parameters = ids?.map { it.toString() }?.toTypedArray() ?: emptyArray()
        val chunks = HashMap<UUID, MutableSet<Long>>()
        val chunkWorlds = HashMap<UUID, MutableSet<UUID>>()
        session.query("SELECT world, x, z, land_id FROM lc_chunks$filter", { row ->
            val land = row.uuid("land_id")
            chunks.getOrPut(land) { HashSet() } += ChunkPos.pack(row.getInt("x"), row.getInt("z"))
            chunkWorlds.getOrPut(land) { HashSet() } += row.uuid("world")
        }, *parameters)
        val members = HashMap<UUID, MutableMap<UUID, LandRole>>()
        session.query("SELECT land_id, player, role FROM lc_members$filter", { row ->
            val role = row.enumOrNull<LandRole>("role")
            if (role == null || role == LandRole.OWNER || role == LandRole.VISITOR) {
                logger.warning("Ignoring invalid member role ${row.getString("role")} in land ${row.getString("land_id")}")
            } else {
                members.getOrPut(row.uuid("land_id")) { HashMap() }[row.uuid("player")] = role
            }
        }, *parameters)
        val customRoles = HashMap<UUID, MutableMap<LandRole, MutableSet<LandPermission>>>()
        session.query("SELECT land_id, role FROM lc_roles${if (filter.isEmpty()) " WHERE" else "$filter AND"} customized = TRUE", { row ->
            row.enumOrNull<LandRole>("role")?.takeIf { it != LandRole.OWNER }?.let { role ->
                customRoles.getOrPut(row.uuid("land_id")) { HashMap() }[role] = HashSet()
            }
        }, *parameters)
        session.query("SELECT land_id, role, permission FROM lc_role_permissions$filter", { row ->
            val role = row.enumOrNull<LandRole>("role")
            val permission = row.enumOrNull<LandPermission>("permission")
            val set = role?.let { customRoles[row.uuid("land_id")]?.get(it) }
            if (set != null && permission != null && !(role == LandRole.VISITOR && permission.management)) set += permission
        }, *parameters)
        val memberPermissions = HashMap<UUID, MutableMap<UUID, MutableMap<LandPermission, Boolean>>>()
        session.query("SELECT land_id, player, permission, allowed FROM lc_member_permissions$filter", { row ->
            row.enumOrNull<LandPermission>("permission")?.let { permission ->
                memberPermissions.getOrPut(row.uuid("land_id")) { HashMap() }
                    .getOrPut(row.uuid("player")) { HashMap() }[permission] = row.getBoolean("allowed")
            }
        }, *parameters)
        val flags = HashMap<UUID, MutableMap<LandFlag, Boolean>>()
        session.query("SELECT land_id, flag, value FROM lc_flags$filter", { row ->
            row.enumOrNull<LandFlag>("flag")?.let { flags.getOrPut(row.uuid("land_id")) { HashMap() }[it] = row.getBoolean("value") }
        }, *parameters)
        val bans = HashMap<UUID, MutableSet<UUID>>()
        session.query("SELECT land_id, player FROM lc_bans$filter", { row ->
            bans.getOrPut(row.uuid("land_id")) { HashSet() } += row.uuid("player")
        }, *parameters)
        val settings = HashMap<UUID, MutableMap<LandSetting, Boolean>>()
        session.query("SELECT land_id, setting, value FROM lc_settings$filter", { row ->
            row.enumOrNull<LandSetting>("setting")?.let { settings.getOrPut(row.uuid("land_id")) { HashMap() }[it] = row.getBoolean("value") }
        }, *parameters)

        return session.query(
            "SELECT id, owner, world, name, anchor_x, anchor_z, created_at, version, home_x, home_y, home_z, home_yaw, home_pitch " +
                "FROM lc_lands$landFilter",
            { row ->
            val id = row.uuid("id")
            val world = row.uuid("world")
            val landChunks = chunks[id].orEmpty()
            if (chunkWorlds[id].orEmpty().any { it != world }) {
                throw IllegalStateException("Land $id has chunks in another world than its own; refusing to load inconsistent data")
            }
            val owner = row.uuid("owner")
            var anchor = ChunkPos.pack(row.getInt("anchor_x"), row.getInt("anchor_z"))
            if (landChunks.isNotEmpty() && anchor !in landChunks) {
                anchor = landChunks.minWith(ChunkPos.ORDER)
                logger.warning("Anchor of land $id was not one of its chunks; using ${ChunkPos.format(anchor)}")
            }
            Land(
                id = id,
                owner = owner,
                world = world,
                name = row.getString("name"),
                createdAt = Instant.ofEpochMilli(row.getLong("created_at")),
                anchor = anchor,
                chunks = landChunks.toSet(),
                members = members[id].orEmpty().filterKeys { it != owner },
                rolePermissions = customRoles[id].orEmpty().mapValues { it.value.toSet() },
                memberPermissions = memberPermissions[id].orEmpty().filterKeys { it != owner }.mapValues { it.value.toMap() },
                flags = flags[id].orEmpty().toMap(),
                settings = settings[id].orEmpty().toMap(),
                version = row.getLong("version"),
                home = row.getDouble("home_x").takeUnless { row.wasNull() }?.let { x ->
                    LandHome(x, row.getDouble("home_y"), row.getDouble("home_z"), row.getFloat("home_yaw"), row.getFloat("home_pitch"))
                },
                bans = bans[id].orEmpty().filter { it != owner }.toSet(),
            )
            },
            *parameters,
        )
    }

    /**
     * Writes [changes] in the given transaction. Throws when the stored state differs from the expected one, for
     * example because another server changed a land in the meantime. Returns the new version of every upserted land.
     *
     * @param versions current versions of lands to delete
     * @param serverId when set, change notices for other servers are written in the same transaction
     */
    fun write(
        session: SqlSession,
        changes: LandChangeSet,
        auditRepository: AuditRepository,
        versions: (UUID) -> Long?,
        serverId: String?,
    ): Map<UUID, Long> {
        val now = System.currentTimeMillis()
        val written = changes.upserts.associate { it.id to saveLand(session, it) }
        if (changes.chunkInserts.isNotEmpty()) {
            // A duplicate primary key aborts the transaction: a chunk can never be assigned twice.
            session.batch(
                "INSERT INTO lc_chunks (world, x, z, land_id, claimed_at) VALUES (?, ?, ?, ?, ?)",
                changes.chunkInserts.map { (chunk, land) -> listOf(chunk.world.toString(), chunk.x, chunk.z, land.toString(), now) },
            )
        }
        changes.chunkMoves.forEach { (chunk, move) ->
            val updated = session.update(
                "UPDATE lc_chunks SET land_id = ? WHERE world = ? AND x = ? AND z = ? AND land_id = ?",
                move.second.toString(), chunk.world.toString(), chunk.x, chunk.z, move.first.toString(),
            )
            if (updated != 1) throw ConcurrentLandModificationException("Chunk $chunk is no longer part of land ${move.first}")
        }
        changes.chunkRemovals.forEach { (chunk, land) -> removeChunk(session, chunk, land) }
        changes.deletes.forEach { land ->
            val version = versions(land) ?: throw ConcurrentLandModificationException("Land $land is unknown")
            val removed = session.update("DELETE FROM lc_lands WHERE id = ? AND version = ?", land.toString(), version)
            if (removed != 1) throw ConcurrentLandModificationException("Land $land was changed or removed by someone else")
        }
        if (changes.audit.isNotEmpty()) auditRepository.insert(session, changes.audit)
        if (serverId != null) {
            val changed = changes.upserts.map { it.id } + changes.deletes
            if (changed.isNotEmpty()) {
                session.batch(
                    "INSERT INTO lc_sync_log (land_id, server_id, created_at) VALUES (?, ?, ?)",
                    changed.distinct().map { listOf(it.toString(), serverId, now) },
                )
            }
        }
        return written
    }

    private fun removeChunk(session: SqlSession, chunk: ChunkKey, land: UUID) {
        val removed = session.update(
            "DELETE FROM lc_chunks WHERE world = ? AND x = ? AND z = ? AND land_id = ?",
            chunk.world.toString(), chunk.x, chunk.z, land.toString(),
        )
        if (removed != 1) throw ConcurrentLandModificationException("Chunk $chunk is not claimed by land $land")
    }

    /** Inserts a new land (version 0) or updates a stored one if its version is unchanged. Returns the new version. */
    private fun saveLand(session: SqlSession, land: Land): Long {
        val id = land.id.toString()
        val version = if (land.version == 0L) {
            session.update(
                "INSERT INTO lc_lands (id, owner, world, name, anchor_x, anchor_z, created_at, version, home_x, home_y, home_z, home_yaw, " +
                    "home_pitch) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?)",
                id, land.owner.toString(), land.world.toString(), land.name,
                ChunkPos.x(land.anchor), ChunkPos.z(land.anchor), land.createdAt.toEpochMilli(),
                land.home?.x, land.home?.y, land.home?.z, land.home?.yaw, land.home?.pitch,
            )
            1L
        } else {
            val updated = session.update(
                "UPDATE lc_lands SET owner = ?, name = ?, anchor_x = ?, anchor_z = ?, home_x = ?, home_y = ?, home_z = ?, home_yaw = ?, " +
                    "home_pitch = ?, version = version + 1 WHERE id = ? AND version = ? AND world = ?",
                land.owner.toString(), land.name, ChunkPos.x(land.anchor), ChunkPos.z(land.anchor),
                land.home?.x, land.home?.y, land.home?.z, land.home?.yaw, land.home?.pitch, id, land.version, land.world.toString(),
            )
            if (updated != 1) throw ConcurrentLandModificationException("Land ${land.id} was changed by someone else")
            land.version + 1
        }

        session.update("DELETE FROM lc_members WHERE land_id = ?", id)
        session.update("DELETE FROM lc_roles WHERE land_id = ?", id)
        session.update("DELETE FROM lc_role_permissions WHERE land_id = ?", id)
        session.update("DELETE FROM lc_member_permissions WHERE land_id = ?", id)
        session.update("DELETE FROM lc_flags WHERE land_id = ?", id)
        session.update("DELETE FROM lc_settings WHERE land_id = ?", id)
        session.update("DELETE FROM lc_bans WHERE land_id = ?", id)
        if (land.bans.isNotEmpty()) session.batch("INSERT INTO lc_bans (land_id, player) VALUES (?, ?)", land.bans.map { listOf(id, it.toString()) })
        if (land.members.isNotEmpty()) {
            session.batch(
                "INSERT INTO lc_members (land_id, player, role) VALUES (?, ?, ?)",
                land.members.map { (player, role) -> listOf(id, player.toString(), role.name) },
            )
        }
        if (land.rolePermissions.isNotEmpty()) {
            session.batch(
                "INSERT INTO lc_roles (land_id, role, customized) VALUES (?, ?, TRUE)",
                land.rolePermissions.keys.map { listOf(id, it.name) },
            )
            val rows = land.rolePermissions.flatMap { (role, permissions) -> permissions.map { listOf(id, role.name, it.name) } }
            if (rows.isNotEmpty()) session.batch("INSERT INTO lc_role_permissions (land_id, role, permission) VALUES (?, ?, ?)", rows)
        }
        val memberRows = land.memberPermissions.flatMap { (player, permissions) ->
            permissions.map { (permission, allowed) -> listOf(id, player.toString(), permission.name, allowed) }
        }
        if (memberRows.isNotEmpty()) {
            session.batch("INSERT INTO lc_member_permissions (land_id, player, permission, allowed) VALUES (?, ?, ?, ?)", memberRows)
        }
        if (land.flags.isNotEmpty()) {
            session.batch("INSERT INTO lc_flags (land_id, flag, value) VALUES (?, ?, ?)", land.flags.map { listOf(id, it.key.name, it.value) })
        }
        if (land.settings.isNotEmpty()) {
            session.batch("INSERT INTO lc_settings (land_id, setting, value) VALUES (?, ?, ?)", land.settings.map { listOf(id, it.key.name, it.value) })
        }
        return version
    }

}
