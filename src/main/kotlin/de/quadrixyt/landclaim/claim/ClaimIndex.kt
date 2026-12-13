package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.ChunkPos
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ClaimIndex {
    private val worlds = ConcurrentHashMap<UUID, ConcurrentHashMap<Long, UUID>>()

    fun landId(world: UUID, chunkX: Int, chunkZ: Int): UUID? = worlds[world]?.get(ChunkPos.pack(chunkX, chunkZ))

    fun landId(key: ChunkKey): UUID? = landId(key.world, key.x, key.z)

    fun landId(world: UUID, packed: Long): UUID? = worlds[world]?.get(packed)

    fun hasClaims(world: UUID): Boolean = worlds[world]?.isNotEmpty() == true

    val size: Int get() = worlds.values.sumOf { it.size }

    internal fun put(key: ChunkKey, land: UUID) {
        worlds.computeIfAbsent(key.world) { ConcurrentHashMap() }[key.packed] = land
    }

    internal fun remove(key: ChunkKey, expected: UUID) {
        worlds[key.world]?.remove(key.packed, expected)
    }

    internal fun clear() = worlds.clear()
}
