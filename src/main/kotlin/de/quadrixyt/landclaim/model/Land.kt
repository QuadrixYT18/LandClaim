package de.quadrixyt.landclaim.model

import java.time.Instant
import java.util.UUID

/** A position inside the land's world. */
data class LandHome(val x: Double, val y: Double, val z: Double, val yaw: Float, val pitch: Float)

/**
 * An immutable snapshot of a land: a side-connected group of chunks of one owner in one world.
 * Changes create a new instance that replaces the previous one atomically.
 *
 * [rolePermissions] only holds roles whose permissions were customised; other roles use the configured defaults.
 * [flags] only holds flags that differ from or were explicitly set against the defaults.
 */
data class Land(
    val id: UUID,
    val owner: UUID,
    val world: UUID,
    val name: String,
    val createdAt: Instant,
    val anchor: Long,
    val chunks: Set<Long>,
    val members: Map<UUID, LandRole> = emptyMap(),
    val rolePermissions: Map<LandRole, Set<LandPermission>> = emptyMap(),
    val memberPermissions: Map<UUID, Map<LandPermission, Boolean>> = emptyMap(),
    val flags: Map<LandFlag, Boolean> = emptyMap(),
    val settings: Map<LandSetting, Boolean> = emptyMap(),
    /** Database version for optimistic locking; 0 for a land that was never stored. */
    val version: Long = 0,
    /** Teleport target of /claim home and /claim visit; null uses the anchor chunk. */
    val home: LandHome? = null,
    /** Players who may not enter the land. */
    val bans: Set<UUID> = emptySet(),
) {
    init {
        require(anchor in chunks || chunks.isEmpty()) { "Anchor chunk must belong to the land" }
        require(owner !in members) { "The owner is not a member" }
        require(members.values.none { it == LandRole.OWNER || it == LandRole.VISITOR }) { "Members are MANAGER or MEMBER" }
    }

    val size: Int get() = chunks.size

    fun setting(setting: LandSetting): Boolean = settings[setting] ?: setting.default

    fun role(player: UUID): LandRole = if (player == owner) LandRole.OWNER else members[player] ?: LandRole.VISITOR

    fun anchorKey(): ChunkKey = ChunkKey.of(world, anchor)

    /** The home if it still lies inside the land (chunks may have been released since it was set). */
    fun validHome(): LandHome? = home?.takeIf { ChunkPos.pack(kotlin.math.floor(it.x).toInt() shr 4, kotlin.math.floor(it.z).toInt() shr 4) in chunks }

    /** Deterministic order used to choose the primary land of a merge: oldest first, then lowest id. */
    companion object {
        val PRIMARY_ORDER: Comparator<Land> = compareBy<Land>({ it.createdAt }, { it.id })
    }
}
