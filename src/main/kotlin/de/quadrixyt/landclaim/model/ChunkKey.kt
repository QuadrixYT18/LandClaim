package de.quadrixyt.landclaim.model

import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.block.Block
import java.util.UUID

/** Packs chunk coordinates into one long: high 32 bits x, low 32 bits z. */
object ChunkPos {
    fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    fun x(packed: Long): Int = (packed shr 32).toInt()

    fun z(packed: Long): Int = packed.toInt()

    /** The four chunks sharing a side with [packed]. Diagonal chunks are not neighbours. */
    fun neighbours(packed: Long): LongArray {
        val x = x(packed)
        val z = z(packed)
        return longArrayOf(pack(x + 1, z), pack(x - 1, z), pack(x, z + 1), pack(x, z - 1))
    }

    /** Deterministic ordering: x first, then z. */
    val ORDER: Comparator<Long> = compareBy<Long>({ x(it) }, { z(it) })

    fun format(packed: Long): String = "${x(packed)}, ${z(packed)}"
}

/** A chunk in a world. Worlds are never connected with each other. */
data class ChunkKey(val world: UUID, val x: Int, val z: Int) {
    val packed: Long get() = ChunkPos.pack(x, z)

    override fun toString(): String = "$world[$x,$z]"

    companion object {
        fun of(world: UUID, packed: Long): ChunkKey = ChunkKey(world, ChunkPos.x(packed), ChunkPos.z(packed))

        fun of(location: Location): ChunkKey = ChunkKey(location.world.uid, location.blockX shr 4, location.blockZ shr 4)

        fun of(block: Block): ChunkKey = ChunkKey(block.world.uid, block.x shr 4, block.z shr 4)

        fun of(chunk: Chunk): ChunkKey = ChunkKey(chunk.world.uid, chunk.x, chunk.z)
    }
}
