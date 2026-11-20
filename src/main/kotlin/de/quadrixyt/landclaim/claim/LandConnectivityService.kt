package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import java.util.ArrayDeque
import java.util.UUID

/** Connected-component analysis over side-adjacent chunks (north, south, east, west; never diagonal). */
class LandConnectivityService(private val index: ClaimIndex, private val lands: LandService) {
    /** Splits [chunks] into side-connected components with a breadth-first search, largest first. */
    fun components(chunks: Set<Long>): List<Set<Long>> {
        val unvisited = HashSet(chunks)
        val result = ArrayList<Set<Long>>()
        val queue = ArrayDeque<Long>()
        while (unvisited.isNotEmpty()) {
            val start = unvisited.first()
            unvisited.remove(start)
            val component = HashSet<Long>()
            queue.add(start)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                component += current
                for (neighbour in ChunkPos.neighbours(current)) {
                    if (unvisited.remove(neighbour)) queue.add(neighbour)
                }
            }
            result += component
        }
        return result.sortedWith(compareByDescending<Set<Long>> { it.size }.thenComparator { a, b -> ChunkPos.ORDER.compare(a.minWith(ChunkPos.ORDER), b.minWith(ChunkPos.ORDER)) })
    }

    fun isConnected(chunks: Set<Long>): Boolean = chunks.size <= 1 || components(chunks).size == 1

    /** Lands of [owner] in [world] that share a side with [chunk]. */
    fun adjacentLands(world: UUID, chunk: Long, owner: UUID): Set<Land> {
        val result = HashSet<Land>()
        for (neighbour in ChunkPos.neighbours(chunk)) {
            val land = index.landId(world, neighbour)?.let(lands::land) ?: continue
            if (land.owner == owner && land.world == world) result += land
        }
        return result
    }

    /** Lands of [owner] in the same world that touch any chunk of [chunks], excluding [except]. */
    fun adjacentLands(world: UUID, chunks: Set<Long>, owner: UUID, except: UUID): Set<Land> {
        val ids = HashSet<UUID>()
        for (chunk in chunks) {
            for (neighbour in ChunkPos.neighbours(chunk)) {
                val id = index.landId(world, neighbour) ?: continue
                if (id != except) ids += id
            }
        }
        return ids.mapNotNull { lands.land(it) }.filter { it.owner == owner && it.world == world }.toSet()
    }
}
