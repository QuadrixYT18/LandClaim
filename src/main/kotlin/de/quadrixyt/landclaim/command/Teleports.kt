package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.ChunkPos
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.paper.SafeTeleport
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Teleports to lands with a warmup (cancelled when the player moves) and a cooldown. The target is searched with
 * Qavlen's [SafeTeleport], which loads chunks asynchronously and never puts players into lava, the void or walls.
 */
class Teleports(
    private val server: Server,
    private val scheduler: PaperScheduler,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
) {
    private val lastTeleport = ConcurrentHashMap<UUID, Long>()
    private val pending = ConcurrentHashMap.newKeySet<UUID>()

    /** The home of [land], or the surface above the middle of its anchor chunk if no valid home is set. */
    fun homeOf(land: Land): Location? {
        val world = server.getWorld(land.world) ?: return null
        land.validHome()?.let { return Location(world, it.x, it.y, it.z, it.yaw, it.pitch) }
        val x = (ChunkPos.x(land.anchor) shl 4) + 8.5
        val z = (ChunkPos.z(land.anchor) shl 4) + 8.5
        // SafeTeleport searches from this height downwards first, which finds the surface.
        return Location(world, x, (world.maxHeight - 2).toDouble(), z)
    }

    fun teleport(player: Player, land: Land) {
        val target = homeOf(land) ?: return messages.send(player, "home.world-missing")
        val settings = config().teleport
        val bypass = player.hasPermission(settings.bypassPermission)
        val now = System.currentTimeMillis()
        val last = lastTeleport[player.uniqueId]
        if (!bypass && last != null && now - last < settings.cooldown.toMillis()) {
            return messages.send(player, "home.cooldown", "seconds" to (settings.cooldown.toMillis() - (now - last) + 999) / 1000)
        }
        if (!pending.add(player.uniqueId)) return messages.send(player, "home.already-pending")
        val warmupTicks = if (bypass) 0L else PaperScheduler.ticks(settings.warmup).takeIf { !settings.warmup.isZero } ?: 0L
        if (warmupTicks == 0L) {
            go(player, land, target)
            return
        }
        messages.send(player, "home.warmup", "land" to land.name, "seconds" to settings.warmup.seconds)
        val start = player.location.clone()
        var elapsed = 0L
        var task: ScheduledTask? = null
        task = scheduler.entityTimer(player, 1, 5, {
            when {
                !pending.contains(player.uniqueId) -> task?.cancel()
                !player.isOnline || player.world != start.world || player.location.distanceSquared(start) > 0.25 -> {
                    pending.remove(player.uniqueId)
                    task?.cancel()
                    if (player.isOnline) messages.actionBar(player, "home.cancelled")
                }
                else -> {
                    elapsed += 5
                    if (elapsed >= warmupTicks) {
                        task?.cancel()
                        go(player, land, target)
                    } else {
                        messages.actionBar(player, "home.countdown", "seconds" to (warmupTicks - elapsed + 19) / 20)
                    }
                }
            }
        }, { pending.remove(player.uniqueId) })
    }

    private fun go(player: Player, land: Land, target: Location) {
        pending.remove(player.uniqueId)
        lastTeleport[player.uniqueId] = System.currentTimeMillis()
        SafeTeleport.teleport(player, target, 4).thenAccept { success ->
            messages.send(player, if (success) "home.teleported" else "home.unsafe", "land" to land.name)
        }
    }

    fun forget(player: Player) {
        pending.remove(player.uniqueId)
    }
}
