package de.quadrixyt.landclaim.audit

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.protection.BlockCategories
import de.quadrixyt.landclaim.protection.ProtectionEngine
import de.quadrixyt.qavlen.paper.PaperScheduler
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.Container
import org.bukkit.block.DoubleChest
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.world.StructureGrowEvent
import org.bukkit.inventory.Inventory
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Records changes after protection decided (MONITOR, ignoring cancelled events). Recording only captures data on the
 * event thread and hands it to [AuditService]; nothing here waits for the database.
 */
class AuditListener(
    private val audit: AuditService,
    private val engine: ProtectionEngine,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
) : Listener {
    private val air: String = Material.AIR.createBlockData().asString

    // ---- Blocks --------------------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (!config().audit.logBlocks) return
        audit.block(ActorInfo.of(event.player), AuditAction.BLOCK_BREAK, event.block.state, afterBreak(event.block))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        if (!config().audit.logBlocks) return
        val actor = ActorInfo.of(event.player)
        if (event is BlockMultiPlaceEvent) {
            event.replacedBlockStates.forEach { audit.block(actor, AuditAction.BLOCK_PLACE, it, it.block.blockData.asString) }
        } else {
            audit.block(actor, AuditAction.BLOCK_PLACE, event.blockReplacedState, event.blockPlaced.blockData.asString)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) {
        if (config().audit.logLiquids) later(ActorInfo.of(event.player), AuditAction.LIQUID_PLACE, event.block.state)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBucketFill(event: PlayerBucketFillEvent) {
        if (config().audit.logLiquids) later(ActorInfo.of(event.player), AuditAction.LIQUID_REMOVE, event.blockClicked.state)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onFlow(event: BlockFromToEvent) {
        val settings = config().audit
        if (!settings.logLiquids || !settings.logLiquidFlow || !event.block.isLiquid) return
        later(ActorInfo.environment("flow"), AuditAction.LIQUID_FLOW, event.toBlock.state)
    }

    /** The resulting state is only known after the event; it is read one tick later on the block's region thread. */
    private fun later(actor: ActorInfo, action: AuditAction, before: BlockState) {
        if (!audit.inScope(before.location)) return
        scheduler.atLater(before.location, 1) { audit.block(actor, action, before, before.block.blockData.asString) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        if (!config().audit.logExplosions || event.entity is org.bukkit.entity.AbstractWindCharge) return
        val player = engine.responsiblePlayer(event.entity)
        val actor = if (player != null) ActorInfo.of(player) else ActorInfo.of(event.entity)
        event.blockList().forEach { audit.block(actor, AuditAction.EXPLOSION, it.state, air) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (!config().audit.logExplosions) return
        val actor = ActorInfo.environment(event.explodedBlockState.type.name)
        event.blockList().forEach { audit.block(actor, AuditAction.EXPLOSION, it.state, air) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBurn(event: BlockBurnEvent) {
        if (config().audit.logBlocks) audit.block(ActorInfo.environment("fire"), AuditAction.BLOCK_BREAK, event.block.state, air)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityChange(event: EntityChangeBlockEvent) {
        if (!config().audit.logBlocks) return
        val player = engine.responsiblePlayer(event.entity)
        val actor = if (player != null) ActorInfo.of(player) else ActorInfo.of(event.entity)
        val action = if (event.blockData.material.isAir) AuditAction.BLOCK_BREAK else AuditAction.BLOCK_PLACE
        audit.block(actor, action, event.block.state, event.blockData.asString)
    }

    private fun afterBreak(block: Block): String {
        val data = block.blockData
        return if (data is org.bukkit.block.data.Waterlogged && data.isWaterlogged) Material.WATER.createBlockData().asString else air
    }

    // ---- Containers ----------------------------------------------------------------------------------------------

    /**
     * Container changes are attributed per click: the contents are captured right before the first click of a player
     * in a tick and compared one tick later, after the server applied it. Several viewers of one container are
     * therefore told apart; only clicks of two players on the same container within the same tick are attributed to
     * the first of them.
     */
    private val pendingClicks = ConcurrentHashMap<Location, UUID>()

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        if (event.action == InventoryAction.NOTHING) return
        track(event.whoClicked as? Player ?: return, event.view.topInventory)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) {
        val top = event.view.topInventory
        if (event.rawSlots.none { it < top.size }) return
        track(event.whoClicked as? Player ?: return, top)
    }

    private fun track(player: Player, inventory: Inventory) {
        if (!config().audit.logContainers) return
        val location = containerLocation(inventory.getHolder(false)) ?: return
        if (!audit.inScope(location)) return
        if (pendingClicks.putIfAbsent(location, player.uniqueId) != null) return
        val before = count(inventory.contents)
        scheduler.atLater(location, 1) {
            pendingClicks.remove(location)
            val after = count(inventory.contents)
            for (key in LinkedHashSet(before.keys + after.keys)) {
                val delta = (after[key] ?: 0) - (before[key] ?: 0)
                if (delta != 0) audit.container(player, location, key, delta)
            }
        }
    }

    /** Hopper and hopper minecart transfers, logged as automated (not restorable) container changes. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHopper(event: InventoryMoveItemEvent) {
        if (!config().audit.logHoppers) return
        val actor = ActorInfo.environment("hopper")
        event.source.location?.let { audit.container(actor, it, event.item, -event.item.amount, Restorability.NONE) }
        event.destination.location?.let { audit.container(actor, it, event.item, event.item.amount, Restorability.NONE) }
    }

    private fun containerLocation(holder: Any?): Location? = when (holder) {
        is DoubleChest -> (holder.leftSide as? Container)?.location ?: holder.location
        is Container -> holder.location
        else -> null
    }?.toBlockLocation()

    /** Sums item amounts by item type and components; the keys are single items. */
    private fun count(contents: Array<ItemStack?>): Map<ItemStack, Int> {
        val result = LinkedHashMap<ItemStack, Int>()
        for (item in contents) {
            if (item == null || item.type.isAir) continue
            result.merge(item.asOne(), item.amount, Int::plus)
        }
        return result
    }

    // ---- Automated block changes -----------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onExtend(event: BlockPistonExtendEvent) {
        piston(event.blocks, event.direction, event.block.getRelative(event.direction))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onRetract(event: BlockPistonRetractEvent) {
        piston(event.blocks, event.direction, event.block.getRelative(event.direction.oppositeFace))
    }

    /** Every position a piston touches (sources, destinations, head) is compared before and after the move. */
    private fun piston(blocks: List<Block>, direction: org.bukkit.block.BlockFace, head: Block) {
        if (!config().audit.logPistons) return
        val positions = LinkedHashSet<Block>()
        blocks.forEach {
            positions += it
            positions += it.getRelative(direction)
            positions += it.getRelative(direction.oppositeFace)
        }
        positions += head
        val actor = ActorInfo.environment("piston")
        positions.forEach { later(actor, AuditAction.BLOCK_PLACE, it.state) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onGrow(event: StructureGrowEvent) {
        if (!config().audit.logGrowth) return
        val actor = event.player?.let { ActorInfo.of(it) } ?: ActorInfo.environment("growth")
        event.blocks.forEach { grown -> audit.block(actor, AuditAction.BLOCK_PLACE, grown.block.state, grown.blockData.asString) }
    }

    // ---- Entities ------------------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDeath(event: EntityDeathEvent) {
        val killer = event.entity.killer ?: return
        if (!BlockCategories.isProtectedEntity(event.entity, allowMonsterDamage = true)) return
        audit.entity(ActorInfo.of(killer), AuditAction.ENTITY_KILL, event.entity)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHangingBreak(event: HangingBreakByEntityEvent) {
        val player = engine.responsiblePlayer(event.remover)
        audit.entity(if (player != null) ActorInfo.of(player) else ActorInfo.of(event.remover), AuditAction.ENTITY_REMOVE, event.entity)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHangingPlace(event: HangingPlaceEvent) {
        audit.entity(ActorInfo.of(event.player), AuditAction.ENTITY_PLACE, event.entity)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityPlace(event: EntityPlaceEvent) {
        audit.entity(ActorInfo.of(event.player), AuditAction.ENTITY_PLACE, event.entity)
    }
}
