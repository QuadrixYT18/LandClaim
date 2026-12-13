package de.quadrixyt.landclaim.visual

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.land.ChunkPos
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.qavlen.paper.PaperScheduler
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Color
import org.bukkit.HeightMap
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Player
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.hypot

class ClaimVisualizer(
    private val lands: LandService,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
) : AutoCloseable {
    private class Session(val until: Long) {
        var task: ScheduledTask? = null
        var frame = 0
        var geometry: Geometry? = null
        var ground: Ground? = null
    }

    private enum class Style(rgb: Int) {
        OWN(0x5CFF5C),
        MEMBER(0x4DD8FF),
        FOREIGN(0xFF3B3B),
        FREE(0xFFD82E),
        ;

        val dust = Particle.DustOptions(Color.fromRGB(rgb), 1.5f)
        val glow = Particle.DustTransition(dust.color, Color.WHITE, 2.0f)
        val fill = Particle.DustOptions(dust.color, 0.7f)
    }

    private data class Point(val x: Double, val z: Double, val style: Style, val fill: Boolean = false, val corner: Boolean = false)
    private data class Geometry(
        val world: UUID,
        val x: Int,
        val z: Int,
        val radius: Int,
        val fill: Boolean,
        val expires: Long,
        val points: List<Point>,
    )
    private val sessions = ConcurrentHashMap<UUID, Session>()

    fun isShowing(player: Player): Boolean = sessions.containsKey(player.uniqueId)

    fun toggle(player: Player): Boolean {
        if (stop(player)) return false
        show(player, config().visualization.duration)
        return isShowing(player)
    }

    fun show(player: Player, duration: Duration) {
        stop(player)
        if (duration.isNegative || duration.isZero) return
        val id = player.uniqueId
        val session = Session(System.nanoTime() + duration.toNanos())
        sessions[id] = session
        val task = scheduler.entityTimer(player, 1, config().visualization.periodTicks.toLong().coerceAtLeast(1), {
            if (sessions[id] === session) {
                if (!player.isOnline || System.nanoTime() - session.until >= 0) {
                    if (sessions.remove(id, session)) session.task?.cancel()
                } else {
                    draw(player, session)
                }
            }
        }, { sessions.remove(id, session) })
        session.task = task
        if (task == null) {
            sessions.remove(id, session)
        } else if (sessions[id] !== session) {
            task.cancel()
        }
    }

    fun stop(player: Player): Boolean {
        val session = sessions.remove(player.uniqueId) ?: return false
        session.task?.cancel()
        return true
    }

    fun forget(player: Player) {
        stop(player)
    }

    override fun close() {
        sessions.keys.toList().forEach { id -> sessions.remove(id)?.task?.cancel() }
    }

    private fun draw(player: Player, session: Session) {
        val settings = config().visualization
        val world = player.world
        val location = player.location
        val cx = location.blockX shr 4
        val cz = location.blockZ shr 4
        val radius = settings.radiusChunks.coerceIn(0, MAX_RADIUS)
        val now = System.nanoTime()
        val old = session.geometry
        val geometry = if (old == null ||
            old.world != world.uid ||
            old.x != cx ||
            old.z != cz ||
            old.radius != radius ||
            old.fill != settings.fillClaimedArea ||
            now - old.expires >= 0
        ) {
            buildGeometry(player, cx, cz, radius, settings.fillClaimedArea, now).also { session.geometry = it }
        } else {
            old
        }
        val previousGround = session.ground
        val ground = if (previousGround == null || previousGround.world.uid != world.uid || now - previousGround.expires >= 0) {
            Ground(world, now + CACHE_NANOS).also { session.ground = it }
        } else {
            previousGround
        }
        val frame = session.frame++
        var budget = PARTICLE_BUDGET
        for ((index, point) in geometry.points.withIndex()) {
            if (budget <= 0) break
            val distance = hypot(point.x - location.x, point.z - location.z)
            if (distance > MAX_DISTANCE || (distance > 32 && index % 2 != 0 && !point.corner)) continue
            if (point.fill && (frame % 2 != 0 || distance > 32)) continue
            val y = ground.at(point.x, point.z) ?: continue
            if (point.fill) {
                player.particle(Particle.DUST, point.x, y + 0.08, point.z, point.style.fill)
                budget--
                continue
            }
            player.particle(Particle.DUST, point.x, y + 0.12, point.z, point.style.dust)
            budget--
            if (point.corner) {
                for (step in 1..6) {
                    if (budget <= 0) break
                    player.particle(Particle.DUST, point.x, y + step * 0.5, point.z, point.style.dust)
                    budget--
                }
            }
            if (budget > 0 && (index - frame).mod(8) == 0) {
                player.particle(Particle.DUST_COLOR_TRANSITION, point.x, y + 0.55, point.z, point.style.glow)
                budget--
            }
        }
    }

    private fun buildGeometry(player: Player, cx: Int, cz: Int, radius: Int, fill: Boolean, now: Long): Geometry {
        val world = player.world.uid
        val points = ArrayList<Point>()
        val fills = ArrayList<Point>()
        for (x in cx - radius..cx + radius) {
            for (z in cz - radius..cz + radius) {
                val land = lands.landAt(world, x, z)
                if (land == null && (x != cx || z != cz)) continue
                val style = when {
                    land == null -> Style.FREE
                    land.owner == player.uniqueId -> Style.OWN
                    land.role(player.uniqueId) != LandRole.VISITOR -> Style.MEMBER
                    else -> Style.FOREIGN
                }
                fun boundary(dx: Int, dz: Int): Boolean = land == null || ChunkPos.pack(x + dx, z + dz) !in land.chunks
                val n = boundary(0, -1)
                val e = boundary(1, 0)
                val s = boundary(0, 1)
                val w = boundary(-1, 0)
                val left = x * 16.0 + INSET
                val right = x * 16.0 + 16 - INSET
                val top = z * 16.0 + INSET
                val bottom = z * 16.0 + 16 - INSET
                fun edge(ax: Double, az: Double, bx: Double, bz: Double) {
                    for (i in 0..16) {
                        val t = i / 16.0
                        points += Point(ax + (bx - ax) * t, az + (bz - az) * t, style)
                    }
                }
                if (n) edge(if (w) left else x * 16.0, top, if (e) right else x * 16.0 + 16, top)
                if (e) edge(right, if (n) top else z * 16.0, right, if (s) bottom else z * 16.0 + 16)
                if (s) edge(if (w) left else x * 16.0, bottom, if (e) right else x * 16.0 + 16, bottom)
                if (w) edge(left, if (n) top else z * 16.0, left, if (s) bottom else z * 16.0 + 16)
                if (n && w) points += Point(left, top, style, corner = true)
                if (n && e) points += Point(right, top, style, corner = true)
                if (s && e) points += Point(right, bottom, style, corner = true)
                if (s && w) points += Point(left, bottom, style, corner = true)
                if (fill && land != null) {
                    for (dx in 4..12 step 8) {
                        for (dz in 4..12 step 8) {
                            fills += Point(x * 16.0 + dx, z * 16.0 + dz, style, fill = true)
                        }
                    }
                }
            }
        }
        val px = player.location.x
        val pz = player.location.z
        val ordered = points.distinct().sortedBy { hypot(it.x - px, it.z - pz) } + fills.sortedBy { hypot(it.x - px, it.z - pz) }
        return Geometry(world, cx, cz, radius, fill, now + CACHE_NANOS, ordered)
    }

    private class Ground(val world: World, val expires: Long) {
        private val heights = HashMap<Long, Double?>()
        fun at(x: Double, z: Double): Double? {
            val bx = floor(x).toInt()
            val bz = floor(z).toInt()
            if (!world.isChunkLoaded(bx shr 4, bz shr 4)) return null
            val key = (bx.toLong() shl 32) or (bz.toLong() and 0xFFFFFFFFL)
            return heights.getOrPut(key) { world.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1.0 }
        }
    }

    private companion object {
        const val INSET = 0.45
        const val MAX_RADIUS = 8
        const val MAX_DISTANCE = 96.0
        const val PARTICLE_BUDGET = 450
        const val CACHE_NANOS = 1_000_000_000L
    }

    // long-distance particles, so borders stay visible from higher up
    private fun <T : Any> Player.particle(type: Particle, x: Double, y: Double, z: Double, data: T) {
        spawnParticle(type, x, y, z, 1, 0.0, 0.0, 0.0, 0.0, data, true)
    }
}
