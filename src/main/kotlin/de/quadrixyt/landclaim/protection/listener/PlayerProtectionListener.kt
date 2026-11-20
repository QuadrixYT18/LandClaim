package de.quadrixyt.landclaim.protection.listener

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.protection.BlockCategories
import de.quadrixyt.landclaim.protection.ProtectionEngine
import io.papermc.paper.event.player.PlayerOpenSignEvent
import org.bukkit.block.Container
import org.bukkit.block.DoubleChest
import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.ChestBoat
import org.bukkit.entity.Entity
import org.bukkit.entity.AbstractVillager
import org.bukkit.entity.Player
import org.bukkit.entity.minecart.HopperMinecart
import org.bukkit.entity.minecart.StorageMinecart
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockFertilizeEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.EntityBlockFormEvent
import org.bukkit.event.block.SignChangeEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketEntityEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.player.PlayerUnleashEntityEvent
import org.bukkit.event.world.PortalCreateEvent

/** Everything a player does directly with blocks and entities. */
class PlayerProtectionListener(private val engine: ProtectionEngine, private val config: () -> LandClaimConfig) : Listener {
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (!engine.check(event.player, event.block, LandPermission.BREAK)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        val player = event.player
        if (event is BlockMultiPlaceEvent) {
            if (event.replacedBlockStates.any { !engine.check(player, it.block, LandPermission.BUILD) }) event.isCancelled = true
            return
        }
        if (!engine.check(player, event.block, LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onSign(event: SignChangeEvent) {
        if (!engine.check(event.player, event.block, LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onOpenSign(event: PlayerOpenSignEvent) {
        if (event.cause == PlayerOpenSignEvent.Cause.PLACE) return
        if (!engine.check(event.player, event.sign.block, LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) {
        val target = event.block
        if (!engine.check(event.player, target, LandPermission.BUILD) || !engine.check(event.player, event.blockClicked, LandPermission.BUILD)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBucketFill(event: PlayerBucketFillEvent) {
        if (!engine.check(event.player, event.blockClicked, LandPermission.BREAK)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBucketEntity(event: PlayerBucketEntityEvent) {
        if (!engine.check(event.player, event.entity.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onFertilize(event: BlockFertilizeEvent) {
        val player = event.player
        if (player != null) {
            if (!engine.check(player, event.block, LandPermission.BUILD)) {
                event.isCancelled = true
                return
            }
            event.blocks.removeIf { !engine.canPlayer(player, it.block, LandPermission.BUILD) }
        } else {
            event.blocks.removeIf { !engine.canAffect(event.block, it.block) }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onFrostWalker(event: EntityBlockFormEvent) {
        val player = event.entity as? Player ?: return
        if (!engine.canPlayer(player, event.block, LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onInteract(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        val player = event.player
        when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> {
                BlockCategories.interaction(block)?.let { permission ->
                    if (event.useInteractedBlock() != Event.Result.DENY && !engine.check(player, block, permission)) {
                        event.setUseInteractedBlock(Event.Result.DENY)
                    }
                }
                val item = event.item
                if (item != null && BlockCategories.modifiesWithItem(item.type) && event.useItemInHand() != Event.Result.DENY) {
                    val target = block.getRelative(event.blockFace)
                    if (!engine.check(player, block, LandPermission.BUILD) || !engine.check(player, target, LandPermission.BUILD)) {
                        event.setUseItemInHand(Event.Result.DENY)
                    }
                }
            }
            Action.LEFT_CLICK_BLOCK -> {
                val relative = block.getRelative(event.blockFace)
                if (BlockCategories.isFire(relative.type) && !engine.check(player, relative, LandPermission.BREAK)) event.isCancelled = true
                if (block.type == org.bukkit.Material.DRAGON_EGG && !engine.check(player, block, LandPermission.BREAK)) event.isCancelled = true
            }
            Action.PHYSICAL -> {
                val land = engine.landAt(block)
                when {
                    BlockCategories.isTrampleTarget(block.type) -> {
                        if (!engine.flag(land, LandFlag.CROP_TRAMPLE) || !engine.canPlayer(player, land, LandPermission.BREAK)) {
                            event.setUseInteractedBlock(Event.Result.DENY)
                        }
                    }
                    BlockCategories.isPressurePlate(block.type) || BlockCategories.interaction(block) == LandPermission.REDSTONE -> {
                        if (!engine.canPlayer(player, land, LandPermission.REDSTONE)) event.setUseInteractedBlock(Event.Result.DENY)
                    }
                }
            }
            else -> Unit
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        if (!canInteract(event.player, event.rightClicked)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onInteractAtEntity(event: PlayerInteractAtEntityEvent) {
        if (!canInteract(event.player, event.rightClicked)) event.isCancelled = true
    }

    private fun canInteract(player: Player, entity: Entity): Boolean {
        val permission = when (entity) {
            is Player -> return true
            is AbstractVillager -> if (config().protection.allowVillagerTrading) return true else LandPermission.ENTITIES
            is StorageMinecart, is HopperMinecart, is ChestBoat -> LandPermission.CONTAINER
            else -> LandPermission.ENTITIES
        }
        return engine.check(player, entity.location, permission)
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) {
        if (!engine.check(event.player, event.rightClicked.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onShear(event: PlayerShearEntityEvent) {
        if (!engine.check(event.player, event.entity.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onLeash(event: PlayerLeashEntityEvent) {
        if (!engine.check(event.player, event.entity.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onUnleash(event: PlayerUnleashEntityEvent) {
        if (!engine.check(event.player, event.entity.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onLectern(event: PlayerTakeLecternBookEvent) {
        val lectern = event.lectern ?: return
        if (!engine.check(event.player, lectern.block, LandPermission.CONTAINER)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onHangingPlace(event: HangingPlaceEvent) {
        val player = event.player ?: return
        if (!engine.check(player, event.block.getRelative(event.blockFace), LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onEntityPlace(event: EntityPlaceEvent) {
        val player = event.player ?: return
        if (!engine.check(player, event.entity.location, LandPermission.BUILD)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onFish(event: PlayerFishEvent) {
        if (event.state != PlayerFishEvent.State.CAUGHT_ENTITY) return
        val caught = event.caught ?: return
        val player = event.player
        val allowed = when {
            caught is Player -> caught == player || (engine.flag(caught.location, LandFlag.PVP) && engine.flag(player.location, LandFlag.PVP))
            BlockCategories.isProtectedEntity(caught, config().protection.allowMonsterDamage) ->
                engine.check(player, caught.location, LandPermission.ENTITIES)
            else -> true
        }
        if (!allowed) event.isCancelled = true
    }

    /** Fallback for every container that is opened by other means than a right click, e.g. plugins or entities. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        val location = when (val holder = event.inventory.holder) {
            is Container -> holder.location
            is DoubleChest -> holder.location
            is StorageMinecart, is HopperMinecart, is ChestBoat -> (holder as Entity).location
            is AbstractHorse -> holder.location
            else -> return
        }
        val permission = if (event.inventory.holder is AbstractHorse) LandPermission.ENTITIES else LandPermission.CONTAINER
        if (!engine.check(player, location, permission)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPortal(event: PortalCreateEvent) {
        val player = engine.responsiblePlayer(event.entity)
        val blocks = event.blocks
        if (blocks.isEmpty()) return
        val allowed = if (player != null) {
            blocks.all { engine.canPlayer(player, it.block, LandPermission.BUILD) }
        } else {
            val first = blocks.first().block
            blocks.all { engine.canAffect(first, it.block) }
        }
        if (!allowed) event.isCancelled = true
    }
}
