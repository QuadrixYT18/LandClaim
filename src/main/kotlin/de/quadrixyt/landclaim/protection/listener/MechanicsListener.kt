package de.quadrixyt.landclaim.protection.listener

import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.protection.BlockCategories
import de.quadrixyt.landclaim.protection.ProtectionEngine
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockIgniteEvent
import io.papermc.paper.event.entity.ItemTransportingEntityValidateTargetEvent
import org.bukkit.event.block.BlockPhysicsEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockRedstoneEvent
import org.bukkit.event.block.BlockSpreadEvent
import org.bukkit.event.block.SpongeAbsorbEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.world.StructureGrowEvent

/** Automated mechanics: pistons, liquids, fire, growth, dispensers, hoppers, redstone and sponges. */
class MechanicsListener(private val engine: ProtectionEngine) : Listener {
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onExtend(event: BlockPistonExtendEvent) {
        if (!pistonAllowed(event.block, event.blocks, event.direction, includeHead = true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onRetract(event: BlockPistonRetractEvent) {
        // Both neighbours along the axis are checked, so the result does not depend on how the direction is reported.
        if (!pistonAllowed(event.block, event.blocks, event.direction, includeHead = false) ||
            !pistonAllowed(event.block, event.blocks, event.direction.oppositeFace, includeHead = false)
        ) {
            event.isCancelled = true
        }
    }

    /** Every moved block (also blocks dragged by slime and honey) must be allowed at its source and destination. */
    private fun pistonAllowed(piston: Block, blocks: List<Block>, direction: BlockFace, includeHead: Boolean): Boolean {
        if (includeHead && !engine.canAffect(piston, piston.getRelative(direction))) return false
        return blocks.all { engine.canAffect(piston, it) && engine.canAffect(piston, it.getRelative(direction)) }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onFlow(event: BlockFromToEvent) {
        val source = event.block
        val target = event.toBlock
        if (!engine.canAffect(source, target)) {
            event.isCancelled = true
            return
        }
        if (source.type != Material.DRAGON_EGG && !engine.flag(target, LandFlag.LIQUID_FLOW) && engine.landAt(target) != null) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onIgnite(event: BlockIgniteEvent) {
        val block = event.block
        val player = event.player ?: engine.responsiblePlayer(event.ignitingEntity)
        val allowed = when (event.cause) {
            BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, BlockIgniteEvent.IgniteCause.FIREBALL, BlockIgniteEvent.IgniteCause.ARROW ->
                when {
                    player != null -> engine.check(player, block, LandPermission.BUILD)
                    event.ignitingBlock != null -> engine.canAffect(event.ignitingBlock!!, block) && engine.flag(block, LandFlag.FIRE_SPREAD)
                    event.ignitingEntity != null -> engine.canAffect(engine.origin(event.ignitingEntity!!), block.location) &&
                        engine.flag(block, LandFlag.FIRE_SPREAD)
                    else -> engine.flag(block, LandFlag.FIRE_SPREAD)
                }
            BlockIgniteEvent.IgniteCause.SPREAD, BlockIgniteEvent.IgniteCause.LAVA ->
                engine.flag(block, LandFlag.FIRE_SPREAD) && (event.ignitingBlock?.let { engine.canAffect(it, block) } ?: true)
            else -> engine.flag(block, LandFlag.FIRE_SPREAD) || player?.let { engine.canPlayer(it, block, LandPermission.BUILD) } == true
        }
        if (!allowed) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBurn(event: BlockBurnEvent) {
        val source = event.ignitingBlock
        if (!engine.flag(event.block, LandFlag.FIRE_SPREAD) || (source != null && !engine.canAffect(source, event.block))) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onSpread(event: BlockSpreadEvent) {
        val source = event.source
        if (BlockCategories.isFire(source.type) && !engine.flag(event.block, LandFlag.FIRE_SPREAD)) {
            event.isCancelled = true
            return
        }
        if (!engine.canAffect(source, event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onGrow(event: StructureGrowEvent) {
        val player: Player? = event.player
        val origin = event.location
        event.blocks.removeIf { state ->
            if (player != null) !engine.canPlayer(player, state.block, LandPermission.BUILD) else !engine.canAffect(origin, state.location)
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDispense(event: BlockDispenseEvent) {
        val dispenser = event.block
        if (event is BlockDispenseArmorEvent) {
            if (!engine.canAffect(dispenser.location, event.targetEntity.location)) event.isCancelled = true
            return
        }
        val facing = (dispenser.blockData as? Directional)?.facing ?: return
        if (!engine.canAffect(dispenser, dispenser.getRelative(facing))) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onMove(event: InventoryMoveItemEvent) {
        val from = event.source.location ?: return
        val to = event.destination.location ?: return
        if (!engine.canAffect(from, to)) {
            event.isCancelled = true
            return
        }
        val at = event.initiator.location ?: return
        if (!engine.flag(at, LandFlag.HOPPERS)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onRedstone(event: BlockRedstoneEvent) {
        if (event.newCurrent > event.oldCurrent && engine.landAt(event.block) != null && !engine.flag(event.block, LandFlag.REDSTONE)) {
            event.newCurrent = event.oldCurrent
        }
    }

    /**
     * A block that loses its support because a neighbour in another land changed (torches, signs, carpets, rails
     * attached across the border) stays in place instead of breaking. Only cross-chunk updates are inspected.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPhysics(event: BlockPhysicsEvent) {
        val block = event.block
        val source = event.sourceBlock
        if (block.x shr 4 == source.x shr 4 && block.z shr 4 == source.z shr 4) return
        if (block.type.isAir || block.blockData.isSupported(block)) return
        if (!engine.canAffect(source, block)) event.isCancelled = true
    }

    /** Copper golems may only move items into containers their own land may affect. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onTransport(event: ItemTransportingEntityValidateTargetEvent) {
        if (event.isAllowed && !engine.canAffect(event.entity.location, event.block.location)) event.isAllowed = false
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onSponge(event: SpongeAbsorbEvent) {
        event.blocks.removeIf { !engine.canAffect(event.block, it.block) }
    }
}
