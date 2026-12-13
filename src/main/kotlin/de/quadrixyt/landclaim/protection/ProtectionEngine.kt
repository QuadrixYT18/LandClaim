package de.quadrixyt.landclaim.protection

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.permission.LandPermissionService
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.AreaEffectCloud
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.TNTPrimed
import org.bukkit.entity.Tameable
import org.bukkit.projectiles.BlockProjectileSource
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

enum class ProtectionState {
    LOADING,

    READY,

    LOCKDOWN,
}

class ProtectionEngine(
    private val permissions: LandPermissionService,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) {
    @Volatile
    var state: ProtectionState = ProtectionState.LOADING

    @Volatile
    private var lands: LandService? = null

    fun attach(lands: LandService) {
        this.lands = lands
    }

    private val bypassing = ConcurrentHashMap.newKeySet<UUID>()
    private val lastNotice = ConcurrentHashMap<UUID, Long>()

    val ready: Boolean get() = state == ProtectionState.READY

    fun landAt(location: Location): Land? = lands?.landAt(location.world.uid, location.blockX shr 4, location.blockZ shr 4)

    fun landAt(block: Block): Land? = lands?.landAt(block.world.uid, block.x shr 4, block.z shr 4)

    fun landAt(world: World, blockX: Int, blockZ: Int): Land? = lands?.landAt(world.uid, blockX shr 4, blockZ shr 4)

    fun isBypassing(player: Player): Boolean {
        val settings = config().admin
        if (!player.hasPermission(settings.bypassPermission)) return false
        return !settings.bypassRequiresToggle || player.uniqueId in bypassing
    }

    fun toggleBypass(player: Player): Boolean =
        if (bypassing.remove(player.uniqueId)) false else bypassing.add(player.uniqueId)

    fun forget(player: Player) {
        bypassing.remove(player.uniqueId)
        lastNotice.remove(player.uniqueId)
    }

    fun canPlayer(player: Player, location: Location, permission: LandPermission): Boolean =
        canPlayer(player, landAt(location), permission)

    fun canPlayer(player: Player, block: Block, permission: LandPermission): Boolean = canPlayer(player, landAt(block), permission)

    fun canPlayer(player: Player, land: Land?, permission: LandPermission): Boolean {
        if (state != ProtectionState.READY) return isBypassing(player) || player.hasPermission(config().admin.lockdownBypassPermission)
        if (land == null) return true
        if (isBypassing(player)) return true
        return permissions.has(land, player.uniqueId, permission)
    }

    fun check(player: Player, location: Location, permission: LandPermission): Boolean = check(player, landAt(location), permission)

    fun check(player: Player, block: Block, permission: LandPermission): Boolean = check(player, landAt(block), permission)

    fun check(player: Player, land: Land?, permission: LandPermission): Boolean {
        if (canPlayer(player, land, permission)) return true
        deny(player, land, permission.name)
        return false
    }

    fun deny(player: Player, land: Land?, what: String) {
        val now = System.currentTimeMillis()
        val cooldown = config().protection.denyMessageCooldownSeconds * 1000L
        val last = lastNotice[player.uniqueId]
        if (last == null || now - last >= cooldown) {
            lastNotice[player.uniqueId] = now
            when {
                state != ProtectionState.READY -> messages.actionBar(player, "protection.lockdown")
                land != null -> messages.actionBar(player, "protection.denied", "land" to land.name, "owner" to Messages.name(land.owner))
            }
        }
        if (config().debug.logDenials) logger.info("Denied $what for ${player.name} in ${land?.name ?: "wilderness"}")
    }

    fun mayEnter(player: Player, land: Land?): Boolean {
        if (land == null) return true
        val banned = player.uniqueId in land.bans
        val closed = land.setting(de.quadrixyt.landclaim.model.LandSetting.DENY_VISITOR_ENTRY) &&
            land.role(player.uniqueId) == de.quadrixyt.landclaim.model.LandRole.VISITOR
        if (!banned && !closed) return true
        return isBypassing(player) || player.hasPermission(config().admin.managePermission)
    }

    fun flag(location: Location, flag: LandFlag): Boolean = flag(landAt(location), flag)

    fun flag(block: Block, flag: LandFlag): Boolean = flag(landAt(block), flag)

    fun flag(land: Land?, flag: LandFlag): Boolean {
        if (state != ProtectionState.READY) return flag in SAFE_WHILE_LOCKED
        return if (land == null) permissions.wildernessFlag(flag) else permissions.flag(land, flag)
    }

    fun canAffect(source: Location, target: Location): Boolean {
        if (source.world.uid != target.world.uid) return canAffect(landAt(source), landAt(target))
        val sx = source.blockX shr 4
        val sz = source.blockZ shr 4
        val tx = target.blockX shr 4
        val tz = target.blockZ shr 4
        if (sx == tx && sz == tz && state == ProtectionState.READY) return true
        val world = source.world.uid
        val service = lands ?: return false
        return canAffect(service.landAt(world, sx, sz), service.landAt(world, tx, tz))
    }

    fun canAffect(source: Block, target: Block): Boolean = canAffect(source.location, target.location)

    fun canAffect(source: Land?, target: Land?): Boolean {
        if (state != ProtectionState.READY) return false
        if (target == null) return source == null || !config().protection.protectWildernessFromClaims
        if (source == null) return false
        if (source.id == target.id) return true
        return config().claims.trustSameOwner && source.owner == target.owner
    }

    fun responsiblePlayer(entity: Entity?): Player? = when (entity) {
        null -> null
        is Player -> entity
        is Projectile -> entity.shooter as? Player
        is TNTPrimed -> responsiblePlayer(entity.source)
        is AreaEffectCloud -> entity.source as? Player
        is Tameable -> entity.ownerUniqueId?.let { entity.server.getPlayer(it) }
        is org.bukkit.entity.LightningStrike -> entity.causingPlayer
        else -> null
    }

    fun origin(entity: Entity): Location = when (entity) {
        is Projectile -> (entity.shooter as? BlockProjectileSource)?.block?.location
            ?: (entity.shooter as? Entity)?.location
            ?: entity.origin
            ?: entity.location
        is TNTPrimed -> entity.origin ?: entity.location
        else -> entity.origin ?: entity.location
    }

    companion object {
        private val SAFE_WHILE_LOCKED = setOf(LandFlag.LIQUID_FLOW, LandFlag.HOPPERS, LandFlag.REDSTONE, LandFlag.MOB_SPAWNING)
    }
}
