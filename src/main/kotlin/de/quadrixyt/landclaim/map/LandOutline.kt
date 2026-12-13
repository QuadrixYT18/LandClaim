package de.quadrixyt.landclaim.map

import de.quadrixyt.landclaim.model.ChunkPos
import kotlin.math.abs

data class Point(val x: Int, val z: Int)

class Outline(val outer: List<Point>, val holes: List<List<Point>>)

object LandOutline {
    private val EAST = Point(1, 0)
    private val SOUTH = Point(0, 1)
    private val WEST = Point(-1, 0)
    private val NORTH = Point(0, -1)

    /** Outline of side-connected [chunks] in block coordinates; corners only, no points along straight edges. */
    fun of(chunks: Set<Long>): Outline? {
        if (chunks.isEmpty()) return null
        // boundary edges walked clockwise (x east, z south), so the land is always on the right
        val edges = HashMap<Point, MutableList<Point>>()
        fun edge(from: Point, direction: Point) {
            edges.getOrPut(from) { ArrayList(2) } += direction
        }
        for (chunk in chunks) {
            val x = ChunkPos.x(chunk)
            val z = ChunkPos.z(chunk)
            if (ChunkPos.pack(x, z - 1) !in chunks) edge(Point(x, z), EAST)
            if (ChunkPos.pack(x + 1, z) !in chunks) edge(Point(x + 1, z), SOUTH)
            if (ChunkPos.pack(x, z + 1) !in chunks) edge(Point(x + 1, z + 1), WEST)
            if (ChunkPos.pack(x - 1, z) !in chunks) edge(Point(x, z + 1), NORTH)
        }

        val rings = ArrayList<List<Point>>()
        while (edges.isNotEmpty()) {
            // never start at a corner where two chunks only touch diagonally
            val start = edges.entries.firstOrNull { it.value.size == 1 }?.key ?: edges.keys.first()
            var position = start
            var direction = take(edges, position, null)
            val ring = ArrayList<Point>()
            ring += position
            while (true) {
                position = Point(position.x + direction.x, position.z + direction.z)
                if (position == start) break
                val next = take(edges, position, direction)
                if (next != direction) ring += position
                direction = next
            }
            rings += ring.map { Point(it.x shl 4, it.z shl 4) }
        }
        val outer = rings.maxBy { abs(area(it)) }
        return Outline(outer, rings.filter { it !== outer })
    }

    // where two edges leave one corner (chunks touching diagonally), turn right first so rings stay simple
    private fun take(edges: MutableMap<Point, MutableList<Point>>, at: Point, heading: Point?): Point {
        val options = edges.getValue(at)
        val choice = if (heading == null) {
            options.first()
        } else {
            val right = Point(-heading.z, heading.x)
            val left = Point(heading.z, -heading.x)
            listOf(right, heading, left).first { it in options }
        }
        options.remove(choice)
        if (options.isEmpty()) edges.remove(at)
        return choice
    }

    private fun area(ring: List<Point>): Long {
        var sum = 0L
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            sum += a.x.toLong() * b.z - b.x.toLong() * a.z
        }
        return sum / 2
    }
}
