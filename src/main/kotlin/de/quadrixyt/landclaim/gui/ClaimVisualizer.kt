package de.quadrixyt.landclaim.gui

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandRole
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

class ClaimVisualizer(
    private val lands: LandService,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
) {
    private class Session(val task: ScheduledTask, val until: Long)

    private val sessions = ConcurrentHashMap<UUID, Session>()

    fun isShowing(player: Player): Boolean = sessions.containsKey(player.uniqueId)

    fun toggle(player: Player): Boolean {
        if (stop(player)) return false
        show(player, config().visualization.duration)
        return true
    }

    fun show(player: Player, duration: Duration) {
        stop(player)
        val period = config().visualization.periodTicks.toLong()
        var frame = 0
        val until = System.currentTimeMillis() + duration.toMillis()
        val task = scheduler.entityTimer(player, 1, period, {
            if (!player.isOnline || System.currentTimeMillis() > until) {
                stop(player)
            } else {
                draw(player, frame++)
            }
        }, { sessions.remove(player.uniqueId) }) ?: return
        sessions[player.uniqueId] = Session(task, until)
    }

    fun stop(player: Player): Boolean {
        val session = sessions.remove(player.uniqueId) ?: return false
        session.task.cancel()
        return true
    }

    fun forget(player: Player) {
        stop(player)
    }

    private fun draw(player: Player, frame: Int) {
        val settings = config().visualization
        val world = player.world
        val worldId = world.uid
        val location = player.location
        val centerX = location.blockX shr 4
        val centerZ = location.blockZ shr 4
        val radius = settings.radiusChunks
        val ground = Ground(world)

        // draw whole lands so outlines aren't cut off at the radius
        val nearby = LinkedHashMap<UUID, Land>()
        for (cx in centerX - radius..centerX + radius) {
            for (cz in centerZ - radius..centerZ + radius) {
                lands.landAt(worldId, cx, cz)?.let { nearby.putIfAbsent(it.id, it) }
            }
        }
        val limit = radius * 4
        for (land in nearby.values) {
            val color = colorFor(player, land)
            for (packed in land.chunks) {
                val cx = ChunkPos.x(packed)
                val cz = ChunkPos.z(packed)
                if (kotlin.math.abs(cx - centerX) > limit || kotlin.math.abs(cz - centerZ) > limit) continue
                outline(player, ground, color, cx, cz, frame) { dx, dz -> ChunkPos.pack(cx + dx, cz + dz) !in land.chunks }
                if (settings.fillClaimedArea && frame % 2 == 0) fill(player, ground, color, cx, cz)
            }
        }
        if (lands.landAt(worldId, centerX, centerZ) == null) {
            outline(player, ground, FREE, centerX, centerZ, frame) { _, _ -> true }
        }
    }

    private fun outline(
        player: Player,
        ground: Ground,
        color: Particle.DustOptions,
        cx: Int,
        cz: Int,
        frame: Int,
        differs: (Int, Int) -> Boolean,
    ) {
        val x0 = (cx shl 4).toDouble()
        val z0 = (cz shl 4).toDouble()
        val x1 = x0 + 16
        val z1 = z0 + 16
        val north = differs(0, -1)
        val east = differs(1, 0)
        val south = differs(0, 1)
        val west = differs(-1, 0)
        // inset so the line is always on the claimed side
        val i = INSET
        if (north) edge(player, ground, color, x0 + if (west) i else 0.0, z0 + i, x1 - if (east) i else 0.0, z0 + i, frame)
        if (east) edge(player, ground, color, x1 - i, z0 + if (north) i else 0.0, x1 - i, z1 - if (south) i else 0.0, frame)
        if (south) edge(player, ground, color, x1 - if (east) i else 0.0, z1 - i, x0 + if (west) i else 0.0, z1 - i, frame)
        if (west) edge(player, ground, color, x0 + i, z1 - if (south) i else 0.0, x0 + i, z0 + if (north) i else 0.0, frame)
        corner(player, ground, color, x0 + i, z0 + i, north && west, frame)
        corner(player, ground, color, x1 - i, z0 + i, north && east, frame)
        corner(player, ground, color, x1 - i, z1 - i, south && east, frame)
        corner(player, ground, color, x0 + i, z1 - i, south && west, frame)
    }

    private fun fill(player: Player, ground: Ground, color: Particle.DustOptions, cx: Int, cz: Int) {
        val fill = fillFor(color)
        for (dx in FILL_OFFSETS) {
            for (dz in FILL_OFFSETS) {
                val x = (cx shl 4) + dx + 0.5
                val z = (cz shl 4) + dz + 0.5
                val y = ground.at(x, z) ?: continue
                player.particle(Particle.DUST, x, y + 0.08, z, fill)
            }
        }
    }

    private class Ground(private val world: World) {
        private val cache = HashMap<Long, Double?>()

        fun at(x: Double, z: Double): Double? {
            val bx = kotlin.math.floor(x).toInt()
            val bz = kotlin.math.floor(z).toInt()
            val key = (bx.toLong() shl 32) or (bz.toLong() and 0xFFFFFFFFL)
            return cache.getOrPut(key) {
                if (!world.isChunkLoaded(Math.floorDiv(bx, 16), Math.floorDiv(bz, 16))) {
                    null
                } else {
                    world.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1.0
                }
            }
        }
    }

    private fun <T : Any> Player.particle(type: Particle, x: Double, y: Double, z: Double, data: T?) {
        spawnParticle(type, x, y, z, 1, 0.0, 0.0, 0.0, 0.0, data, true)
    }

    private fun edge(
        player: Player,
        ground: Ground,
        color: Particle.DustOptions,
        ax: Double,
        az: Double,
        bx: Double,
        bz: Double,
        frame: Int,
    ) {
        val glow = glowFor(color)
        val steps = 32
        for (i in 0..steps) {
            val t = i / steps.toDouble()
            val x = ax + (bx - ax) * t
            val z = az + (bz - az) * t
            val y = ground.at(x, z) ?: continue
            player.particle(Particle.DUST, x, y + 0.12, z, color)
            if ((i - frame).mod(DASH) < DASH_ON) player.particle(Particle.DUST_COLOR_TRANSITION, x, y + 0.6, z, glow)
        }
    }

    private fun corner(player: Player, ground: Ground, color: Particle.DustOptions, x: Double, z: Double, outer: Boolean, frame: Int) {
        if (!outer) return
        val base = ground.at(x, z) ?: return
        var height = 0.0
        while (height <= PILLAR_HEIGHT) {
            player.particle(Particle.DUST, x, base + 0.12 + height, z, color)
            height += 0.4
        }
        val rise = (frame % CORNER_STEPS) * (PILLAR_HEIGHT / CORNER_STEPS)
        player.particle<Any>(Particle.END_ROD, x, base + 0.2 + rise, z, null)
    }

    private fun colorFor(player: Player, land: Land): Particle.DustOptions = when {
        land.owner == player.uniqueId -> OWN
        land.role(player.uniqueId) != LandRole.VISITOR -> MEMBER
        else -> FOREIGN
    }

    private fun glowFor(color: Particle.DustOptions): Particle.DustTransition = when (color) {
        OWN -> OWN_GLOW
        MEMBER -> MEMBER_GLOW
        FOREIGN -> FOREIGN_GLOW
        else -> FREE_GLOW
    }

    private fun fillFor(color: Particle.DustOptions): Particle.DustOptions = when (color) {
        OWN -> OWN_FILL
        MEMBER -> MEMBER_FILL
        FOREIGN -> FOREIGN_FILL
        else -> FREE_FILL
    }

    private companion object {
        const val INSET = 0.45
        val FILL_OFFSETS = intArrayOf(2, 6, 10, 14)
        const val DASH = 8
        const val DASH_ON = 4
        const val CORNER_STEPS = 10
        const val PILLAR_HEIGHT = 3.2

        val OWN = Particle.DustOptions(Color.fromRGB(0x5C, 0xFF, 0x5C), 2.0f)
        val MEMBER = Particle.DustOptions(Color.fromRGB(0x4D, 0xD8, 0xFF), 2.0f)
        val FOREIGN = Particle.DustOptions(Color.fromRGB(0xFF, 0x3B, 0x3B), 2.0f)
        val FREE = Particle.DustOptions(Color.fromRGB(0xFF, 0xD8, 0x2E), 1.8f)

        val OWN_GLOW = Particle.DustTransition(OWN.color, Color.WHITE, 2.4f)
        val MEMBER_GLOW = Particle.DustTransition(MEMBER.color, Color.WHITE, 2.4f)
        val FOREIGN_GLOW = Particle.DustTransition(FOREIGN.color, Color.WHITE, 2.4f)
        val FREE_GLOW = Particle.DustTransition(FREE.color, Color.WHITE, 2.2f)

        val OWN_FILL = Particle.DustOptions(OWN.color, 0.9f)
        val MEMBER_FILL = Particle.DustOptions(MEMBER.color, 0.9f)
        val FOREIGN_FILL = Particle.DustOptions(FOREIGN.color, 0.9f)
        val FREE_FILL = Particle.DustOptions(FREE.color, 0.9f)
    }
}
