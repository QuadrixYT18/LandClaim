package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandSetting
import java.time.Instant
import java.util.UUID

data class SplitPlan(val keeper: Land, val created: List<Land>)

/**
 * Splits a land whose remaining chunks are no longer side-connected.
 *
 * The component containing the anchor chunk keeps the land id and every setting. If the anchor itself was removed,
 * the largest component keeps the id (ties: the component with the lowest chunk) and gets the chunk closest to the old
 * anchor as new anchor. Every other component becomes a new land with a new id, the name "<name>-<n>", a copy of
 * flags, settings and role permissions, and the members if INHERIT_MEMBERS_ON_SPLIT is enabled.
 */
class LandSplitService(private val connectivity: LandConnectivityService) {
    fun components(remaining: Set<Long>): List<Set<Long>> = connectivity.components(remaining)

    fun plan(land: Land, remaining: Set<Long>, now: Instant, takenNames: Set<String>, nameLimit: Int): SplitPlan {
        require(remaining.isNotEmpty()) { "A split needs remaining chunks" }
        val components = connectivity.components(remaining)
        val keeperComponent = components.firstOrNull { land.anchor in it } ?: components.first()
        val keeper = land.copy(chunks = keeperComponent, anchor = anchorFor(keeperComponent, land.anchor)).let { it.copy(home = it.validHome()) }
        if (components.size == 1) return SplitPlan(keeper, emptyList())

        val inherit = land.setting(LandSetting.INHERIT_MEMBERS_ON_SPLIT)
        val names = HashSet(takenNames)
        var counter = 2
        val created = components.filter { it !== keeperComponent }.map { component ->
            var name: String
            do {
                val suffix = "-${counter++}"
                name = land.name.take(nameLimit - suffix.length) + suffix
            } while (name in names)
            names += name
            Land(
                id = UUID.randomUUID(),
                owner = land.owner,
                world = land.world,
                name = name,
                createdAt = now,
                anchor = anchorFor(component, land.anchor),
                chunks = component,
                members = if (inherit) land.members else emptyMap(),
                rolePermissions = land.rolePermissions,
                memberPermissions = if (inherit) land.memberPermissions else emptyMap(),
                flags = land.flags,
                settings = land.settings,
                bans = land.bans,
            )
        }
        return SplitPlan(keeper, created)
    }

    /** Keeps [previous] when possible, otherwise the closest chunk to it (ties by coordinates). */
    fun anchorFor(chunks: Set<Long>, previous: Long): Long {
        if (previous in chunks) return previous
        val px = ChunkPos.x(previous).toLong()
        val pz = ChunkPos.z(previous).toLong()
        return chunks.minWith(
            compareBy<Long> {
                val dx = ChunkPos.x(it) - px
                val dz = ChunkPos.z(it) - pz
                dx * dx + dz * dz
            }.then(ChunkPos.ORDER),
        )
    }
}
