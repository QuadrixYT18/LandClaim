package de.quadrixyt.landclaim.land

object ChunkPos {
    fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    fun x(packed: Long): Int = (packed shr 32).toInt()

    fun z(packed: Long): Int = packed.toInt()

    fun neighbours(packed: Long): LongArray {
        val x = x(packed)
        val z = z(packed)
        return longArrayOf(pack(x + 1, z), pack(x - 1, z), pack(x, z + 1), pack(x, z - 1))
    }

    val ORDER: Comparator<Long> = compareBy<Long>({ x(it) }, { z(it) })

    fun format(packed: Long): String = "${x(packed)}, ${z(packed)}"
}
