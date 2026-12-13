package de.quadrixyt.landclaim.protection.listener

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.protection.ProtectionEngine
import de.quadrixyt.landclaim.protection.ProtectionState
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.vehicle.VehicleMoveEvent
import org.bukkit.entity.Player
import de.quadrixyt.qavlen.paper.SafeTeleport

/** Lockdown handling, entry notifications and per-player cleanup. */
class SessionListener(
    private val engine: ProtectionEngine,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
    private val onJoin: (org.bukkit.entity.Player) -> Unit,
    private val onQuit: (org.bukkit.entity.Player) -> Unit = {},
) : Listener {
    @EventHandler(priority = EventPriority.LOWEST)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        if (engine.state != ProtectionState.READY && !player.hasPermission(config().admin.lockdownBypassPermission)) {
            player.kick(messages.render(player, "protection.lockdown-kick"))
            return
        }
        onJoin(player)
        val here = engine.landAt(player.location)
        if (!engine.mayEnter(player, here)) {
            SafeTeleport.teleport(player, player.world.spawnLocation)
            messages.send(player, "land.entry-denied-join", "land" to here!!.name)
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        engine.forget(event.player)
        onQuit(event.player)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onEntry(event: PlayerMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.blockX shr 4 == to.blockX shr 4 && from.blockZ shr 4 == to.blockZ shr 4 && from.world == to.world) return
        val target = engine.landAt(to) ?: return
        if (engine.landAt(from)?.id == target.id || engine.mayEnter(event.player, target)) return
        event.isCancelled = true
        messages.actionBar(event.player, denial(event.player, target), "land" to target.name)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        when (event.cause) {
            PlayerTeleportEvent.TeleportCause.ENDER_PEARL, PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT,
            PlayerTeleportEvent.TeleportCause.SPECTATE, PlayerTeleportEvent.TeleportCause.END_GATEWAY,
            -> Unit
            else -> return
        }
        val target = engine.landAt(event.to)
        if (!engine.mayEnter(event.player, target)) {
            event.isCancelled = true
            messages.actionBar(event.player, denial(event.player, target!!), "land" to target.name)
        }
    }

    /** Players riding into a closed land are dismounted at the border. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onVehicleMove(event: VehicleMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.blockX shr 4 == to.blockX shr 4 && from.blockZ shr 4 == to.blockZ shr 4) return
        val target = engine.landAt(to) ?: return
        if (engine.landAt(from)?.id == target.id) return
        for (passenger in event.vehicle.passengers) {
            val player = passenger as? Player ?: continue
            if (engine.mayEnter(player, target)) continue
            event.vehicle.removePassenger(player)
            player.teleportAsync(from.clone().apply { yaw = player.location.yaw; pitch = player.location.pitch })
            messages.actionBar(player, denial(player, target), "land" to target.name)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.blockX shr 4 == to.blockX shr 4 && from.blockZ shr 4 == to.blockZ shr 4 && from.world == to.world) return
        val previous = engine.landAt(from)
        val next = engine.landAt(to)
        if (previous?.id == next?.id) return
        when {
            next != null && next.setting(LandSetting.ENTRY_NOTIFICATIONS) ->
                messages.actionBar(event.player, "land.enter", "land" to next.name, "owner" to Messages.name(next.owner))
            next == null && previous != null && previous.setting(LandSetting.ENTRY_NOTIFICATIONS) ->
                messages.actionBar(event.player, "land.leave", "land" to previous.name)
        }
    }

    private fun denial(player: Player, land: de.quadrixyt.landclaim.model.Land): String =
        if (player.uniqueId in land.bans) "land.banned" else "land.entry-denied"
}
