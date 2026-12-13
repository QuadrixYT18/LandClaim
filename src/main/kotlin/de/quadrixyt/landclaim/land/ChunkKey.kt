package de.quadrixyt.landclaim.land

import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.block.Block
import java.util.UUID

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
