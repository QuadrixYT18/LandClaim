package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.permission.LandPermissionService
import de.quadrixyt.landclaim.storage.AuditQuery
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `/claim inspect`: while enabled, a left click shows the history of the clicked block and a right click the history of
 * the position in front of it (where blocks were placed or removed). Clicks are cancelled, so nothing is changed.
 * The history is read asynchronously from the audit log.
 */
class Inspector(
    private val lands: LandService,
    private val permissions: LandPermissionService,
    private val audit: AuditService,
    private val messages: Messages,
    private val replies: Replies,
    private val config: () -> LandClaimConfig,
) : Listener {
    private val active = ConcurrentHashMap.newKeySet<UUID>()
    private val dates = DateTimeFormatter.ofPattern("dd.MM. HH:mm").withZone(ZoneId.systemDefault())

    /** Toggles inspect mode and returns the new state. */
    fun toggle(player: Player): Boolean = if (active.remove(player.uniqueId)) false else active.add(player.uniqueId)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onClick(event: PlayerInteractEvent) {
        val player = event.player
        if (player.uniqueId !in active || event.hand != EquipmentSlot.HAND) return
        val clicked = event.clickedBlock ?: return
        val block = when (event.action) {
            Action.LEFT_CLICK_BLOCK -> clicked
            Action.RIGHT_CLICK_BLOCK -> clicked.getRelative(event.blockFace)
            else -> return
        }
        event.isCancelled = true
        show(player, block)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        active.remove(event.player.uniqueId)
    }

    private fun show(player: Player, block: Block) {
        val land = lands.landAt(block.world.uid, block.x shr 4, block.z shr 4)
        val admin = player.hasPermission(config().admin.rollbackPermission)
        if (!admin && (land == null || !permissions.has(land, player.uniqueId, LandPermission.MANAGE_SETTINGS))) {
            return messages.actionBar(player, "history.no-access")
        }
        val query = AuditQuery(
            world = block.world.uid,
            minX = block.x, maxX = block.x,
            minY = block.y, maxY = block.y,
            minZ = block.z, maxZ = block.z,
            limit = 8,
        )
        replies.handle(player, audit.query(query)) { entries ->
            messages.send(player, "inspect.header", "x" to block.x, "y" to block.y, "z" to block.z)
            if (entries.isEmpty()) return@handle messages.send(player, "inspect.empty")
            entries.forEach { entry ->
                val record = entry.record
                fun short(data: String?) = data?.substringAfter("minecraft:")?.substringBefore('[') ?: "-"
                val change = when {
                    record.action.blockChange -> "${short(record.before)} → ${short(record.after)}"
                    record.action.containerChange -> "${record.amount}× ${record.details ?: ""}"
                    else -> record.details ?: ""
                }
                messages.send(
                    player,
                    "inspect.entry",
                    "time" to dates.format(record.time),
                    "actor" to record.actorName,
                    "action" to record.action.name.lowercase(),
                    "change" to change,
                    "rolled-back" to if (entry.rolledBackBy != null) "↺" else "",
                )
            }
        }
    }
}
