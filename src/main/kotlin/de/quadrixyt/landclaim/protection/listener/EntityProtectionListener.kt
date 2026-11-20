package de.quadrixyt.landclaim.protection.listener

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.protection.BlockCategories
import de.quadrixyt.landclaim.protection.ProtectionEngine
import org.bukkit.block.Block
import org.bukkit.entity.AbstractWindCharge
import org.bukkit.entity.AreaEffectCloud
import org.bukkit.entity.Creeper
import org.bukkit.entity.EnderDragon
import org.bukkit.entity.Enemy
import org.bukkit.entity.Entity
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.Vehicle
import org.bukkit.entity.Wither
import org.bukkit.entity.WitherSkull
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.EntityBlockFormEvent
import org.bukkit.event.block.TNTPrimeEvent
import org.bukkit.event.entity.AreaEffectCloudApplyEvent
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.entity.PotionSplashEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.hanging.HangingBreakEvent
import org.bukkit.event.raid.RaidTriggerEvent
import org.bukkit.event.vehicle.VehicleDamageEvent
import org.bukkit.event.weather.LightningStrikeEvent
import org.bukkit.event.vehicle.VehicleDestroyEvent
import org.bukkit.potion.PotionEffect

/** Entity damage, PvP, explosions, mob griefing, projectiles, potions and spawning. */
class EntityProtectionListener(private val engine: ProtectionEngine, private val config: () -> LandClaimConfig) : Listener {
    // ---- Damage --------------------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDamageByEntity(event: EntityDamageByEntityEvent) {
        if (!allowedDamage(event.entity, event.damager, notify = true)) event.isCancelled = true
    }

    /** Explosions of beds, respawn anchors and other blocks hurting protected entities. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDamage(event: EntityDamageEvent) {
        if (event is EntityDamageByEntityEvent) return
        if (event.cause != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) return
        val victim = event.entity
        if (victim is Player || !BlockCategories.isProtectedEntity(victim, config().protection.allowMonsterDamage)) return
        val land = engine.landAt(victim.location) ?: return
        val source = event.damageSource.damageLocation ?: victim.location
        if (!engine.flag(land, LandFlag.EXPLOSIONS) || !engine.canAffect(source, victim.location)) event.isCancelled = true
    }

    private fun allowedDamage(victim: Entity, damager: Entity, notify: Boolean): Boolean {
        val attacker = engine.responsiblePlayer(damager)
        if (victim is Player) {
            if (attacker == null || attacker == victim) return true
            val allowed = engine.flag(victim.location, LandFlag.PVP) && engine.flag(attacker.location, LandFlag.PVP)
            if (!allowed && notify) engine.deny(attacker, engine.landAt(victim.location) ?: engine.landAt(attacker.location), "PVP")
            return allowed || engine.isBypassing(attacker)
        }
        if (!BlockCategories.isProtectedEntity(victim, config().protection.allowMonsterDamage)) return true
        val land = engine.landAt(victim.location) ?: return true
        if (attacker != null) {
            return if (notify) engine.check(attacker, land, LandPermission.ENTITIES) else engine.canPlayer(attacker, land, LandPermission.ENTITIES)
        }
        if (isExplosive(damager)) {
            return engine.flag(land, LandFlag.EXPLOSIONS) && engine.canAffect(engine.origin(damager), victim.location)
        }
        if (damager is Projectile || damager is AreaEffectCloud) return engine.canAffect(engine.origin(damager), victim.location)
        return true
    }

    private fun isExplosive(entity: Entity): Boolean =
        entity is org.bukkit.entity.Explosive || entity is org.bukkit.entity.TNTPrimed || entity is Creeper ||
            entity is org.bukkit.entity.EnderCrystal || entity is org.bukkit.entity.minecart.ExplosiveMinecart

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onHangingBreakByEntity(event: HangingBreakByEntityEvent) {
        val remover = event.remover
        val player = engine.responsiblePlayer(remover)
        val location = event.entity.location
        val allowed = when {
            player != null -> engine.check(player, location, LandPermission.ENTITIES)
            event.cause == HangingBreakEvent.RemoveCause.EXPLOSION || isExplosive(remover) ->
                engine.flag(location, LandFlag.EXPLOSIONS) && engine.canAffect(engine.origin(remover), location)
            else -> engine.canAffect(engine.origin(remover), location)
        }
        if (!allowed) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onHangingBreak(event: HangingBreakEvent) {
        if (event is HangingBreakByEntityEvent) return
        if (event.cause == HangingBreakEvent.RemoveCause.EXPLOSION && !engine.flag(event.entity.location, LandFlag.EXPLOSIONS)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onVehicleDamage(event: VehicleDamageEvent) {
        if (!vehicleAllowed(event.vehicle, event.attacker)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onVehicleDestroy(event: VehicleDestroyEvent) {
        if (!vehicleAllowed(event.vehicle, event.attacker)) event.isCancelled = true
    }

    private fun vehicleAllowed(vehicle: Vehicle, attacker: Entity?): Boolean {
        val player = engine.responsiblePlayer(attacker)
        if (player != null) return engine.check(player, vehicle.location, LandPermission.ENTITIES)
        if (attacker == null) return true
        return engine.canAffect(engine.origin(attacker), vehicle.location)
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPotion(event: PotionSplashEvent) {
        val shooter = event.potion.shooter as? Player ?: return
        if (event.potion.effects.none(::harmful)) return
        for (entity in event.affectedEntities) {
            if (entity != shooter && !allowedDamage(entity, event.potion, notify = false)) event.setIntensity(entity, 0.0)
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onCloud(event: AreaEffectCloudApplyEvent) {
        val cloud = event.entity
        val shooter = cloud.source as? Player ?: return
        val effects = cloud.customEffects + (cloud.basePotionType?.potionEffects ?: emptyList())
        if (effects.none(::harmful)) return
        event.affectedEntities.removeIf { it != shooter && !allowedDamage(it, cloud, notify = false) }
    }

    private fun harmful(effect: PotionEffect): Boolean = effect.type.effectCategory == org.bukkit.potion.PotionEffectType.Category.HARMFUL

    // ---- Block changes by entities -------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onEntityChangeBlock(event: EntityChangeBlockEvent) {
        if (!entityMayChange(event.entity, event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onEntityForm(event: EntityBlockFormEvent) {
        if (event.entity is Player) return
        if (!entityMayChange(event.entity, event.block)) event.isCancelled = true
    }

    private fun entityMayChange(entity: Entity, block: Block): Boolean {
        val player = engine.responsiblePlayer(entity)
        if (player != null) return engine.check(player, block, LandPermission.BUILD)
        return when (entity) {
            is FallingBlock -> engine.canAffect(engine.origin(entity), block.location)
            is Projectile -> engine.canAffect(engine.origin(entity), block.location)
            is Wither, is EnderDragon, is WitherSkull -> engine.flag(block, LandFlag.MOB_GRIEFING)
            is LivingEntity -> exempt(entity) || engine.flag(block, LandFlag.MOB_GRIEFING)
            else -> engine.canAffect(entity.location, block.location)
        }
    }

    private fun exempt(entity: Entity): Boolean = config().protection.mobGriefingExempt.any { it.equals(entity.type.name, ignoreCase = true) }

    /** Non-player entities triggering blocks physically: projectiles on buttons, mobs trampling farmland. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onEntityInteract(event: EntityInteractEvent) {
        val entity = event.entity
        val block = event.block
        val player = engine.responsiblePlayer(entity)
        val allowed = when {
            player != null -> engine.canPlayer(player, block, if (BlockCategories.isTrampleTarget(block.type)) LandPermission.BREAK else LandPermission.REDSTONE) &&
                (!BlockCategories.isTrampleTarget(block.type) || engine.flag(block, LandFlag.CROP_TRAMPLE))
            BlockCategories.isTrampleTarget(block.type) -> engine.flag(block, LandFlag.CROP_TRAMPLE)
            entity is Projectile -> engine.canAffect(engine.origin(entity), block.location)
            else -> true
        }
        if (!allowed) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onSpawn(event: CreatureSpawnEvent) {
        if (event.entity !is Enemy) return
        when (event.spawnReason) {
            CreatureSpawnEvent.SpawnReason.NATURAL, CreatureSpawnEvent.SpawnReason.PATROL, CreatureSpawnEvent.SpawnReason.REINFORCEMENTS,
            CreatureSpawnEvent.SpawnReason.JOCKEY, CreatureSpawnEvent.SpawnReason.VILLAGE_INVASION, CreatureSpawnEvent.SpawnReason.MOUNT,
            CreatureSpawnEvent.SpawnReason.RAID, CreatureSpawnEvent.SpawnReason.TRAP,
            -> if (!engine.flag(event.location, LandFlag.MOB_SPAWNING)) event.isCancelled = true
            else -> Unit
        }
    }

    /** Raids started by a player with Bad Omen inside a land need building rights there. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onRaid(event: RaidTriggerEvent) {
        val land = engine.landAt(event.raid.location) ?: return
        if (!engine.check(event.player, land, LandPermission.BUILD)) event.isCancelled = true
    }

    /** Lightning summoned with a Channeling trident (fire, transformations, damage) needs ENTITIES rights. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onLightning(event: LightningStrikeEvent) {
        if (event.cause != LightningStrikeEvent.Cause.TRIDENT) return
        val player = event.lightning.causingPlayer ?: return
        if (!engine.check(player, event.lightning.location, LandPermission.ENTITIES)) event.isCancelled = true
    }

    // ---- Explosions ----------------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        val entity = event.entity
        val origin = engine.origin(entity)
        val sourceLand = engine.landAt(origin)
        val player = engine.responsiblePlayer(entity)
        if (entity is AbstractWindCharge) {
            // Wind charges toggle doors, buttons and levers instead of destroying blocks.
            event.blockList().removeIf { block ->
                val permission = BlockCategories.interaction(block) ?: LandPermission.BUILD
                if (player != null) {
                    !engine.canPlayer(player, block, permission)
                } else {
                    !engine.canAffect(sourceLand, engine.landAt(block)) || !engine.flag(block, LandFlag.MOB_GRIEFING)
                }
            }
            return
        }
        val mob = entity is Creeper || entity is Wither || entity is WitherSkull || entity is EnderDragon ||
            (entity is Projectile && entity.shooter is LivingEntity && entity.shooter !is Player)
        filter(event.blockList(), sourceLand, mob)
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        filter(event.blockList(), engine.landAt(event.block), mob = false)
    }

    private fun filter(blocks: MutableList<Block>, source: Land?, mob: Boolean) {
        val cache = HashMap<Long, Boolean>()
        blocks.removeIf { block ->
            val key = de.quadrixyt.landclaim.model.ChunkPos.pack(block.x shr 4, block.z shr 4)
            !cache.getOrPut(key) {
                val land = engine.landAt(block)
                engine.flag(land, LandFlag.EXPLOSIONS) && engine.canAffect(source, land) && (!mob || engine.flag(land, LandFlag.MOB_GRIEFING))
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPrime(event: TNTPrimeEvent) {
        val block = event.block
        val land = engine.landAt(block)
        if (!engine.flag(land, LandFlag.EXPLOSIONS) && land != null) {
            event.isCancelled = true
            return
        }
        val player = engine.responsiblePlayer(event.primingEntity)
        val allowed = when {
            player != null -> engine.check(player, land, LandPermission.BUILD)
            event.primingBlock != null -> engine.canAffect(event.primingBlock!!, block)
            event.primingEntity != null -> engine.canAffect(engine.origin(event.primingEntity!!), block.location)
            else -> true
        }
        if (!allowed) event.isCancelled = true
    }

}
