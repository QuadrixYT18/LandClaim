package de.quadrixyt.landclaim.land

import java.time.Instant
import java.util.UUID
import kotlin.math.floor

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
    val version: Long = 0,
    val home: LandHome? = null,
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

    fun validHome(): LandHome? = home?.takeIf { home ->
        val chunk = ChunkPos.pack(floor(home.x).toInt() shr 4, floor(home.z).toInt() shr 4)
        chunk in chunks
    }

    companion object {
        val PRIMARY_ORDER: Comparator<Land> = compareBy<Land>({ it.createdAt }, { it.id })
    }
}
