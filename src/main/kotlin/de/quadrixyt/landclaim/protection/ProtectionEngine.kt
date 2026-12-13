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
    /** Claims are not loaded yet. Everything that could change a claim is denied. */
    LOADING,

    READY,

    /** Claims could not be loaded. Non-admins cannot join and world changes are denied. */
    LOCKDOWN,
}

/**
 * The single place that decides what is allowed. Every listener asks the engine; no listener has its own rules.
 *
 * - Player actions: [canPlayer] (land permissions, admin bypass).
 * - Mechanics crossing chunk borders: [canAffect] (source and target must be the same land, or the same owner if
 *   configured; unclaimed targets are never protected, claimed targets are protected from everything outside).
 * - Environment switches: [flag].
 *
 * All checks only read the in-memory index and never touch the database.
 */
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

    /** Connects the loaded land state. Until then no land is known and nothing is [ready]. */
    fun attach(lands: LandService) {
        this.lands = lands
    }

    private val bypassing = ConcurrentHashMap.newKeySet<UUID>()
    private val lastNotice = ConcurrentHashMap<UUID, Long>()

    val ready: Boolean get() = state == ProtectionState.READY

    fun landAt(location: Location): Land? = lands?.landAt(location.world.uid, location.blockX shr 4, location.blockZ shr 4)

    fun landAt(block: Block): Land? = lands?.landAt(block.world.uid, block.x shr 4, block.z shr 4)

    fun landAt(world: World, blockX: Int, blockZ: Int): Land? = lands?.landAt(world.uid, blockX shr 4, blockZ shr 4)

    // ---- Admin bypass -------------------------------------------------------------------------------------------

    fun isBypassing(player: Player): Boolean {
        val settings = config().admin
        if (!player.hasPermission(settings.bypassPermission)) return false
        return !settings.bypassRequiresToggle || player.uniqueId in bypassing
    }

    /** Toggles bypass mode and returns the new state. */
    fun toggleBypass(player: Player): Boolean =
        if (bypassing.remove(player.uniqueId)) false else bypassing.add(player.uniqueId)

    fun forget(player: Player) {
        bypassing.remove(player.uniqueId)
        lastNotice.remove(player.uniqueId)
    }

    // ---- Player actions ------------------------------------------------------------------------------------------

    /** Whether [player] may perform [permission] at [location]. Unclaimed land is not protected. */
    fun canPlayer(player: Player, location: Location, permission: LandPermission): Boolean =
        canPlayer(player, landAt(location), permission)

    fun canPlayer(player: Player, block: Block, permission: LandPermission): Boolean = canPlayer(player, landAt(block), permission)

    fun canPlayer(player: Player, land: Land?, permission: LandPermission): Boolean {
        if (state != ProtectionState.READY) return isBypassing(player) || player.hasPermission(config().admin.lockdownBypassPermission)
        if (land == null) return true
        if (isBypassing(player)) return true
        return permissions.has(land, player.uniqueId, permission)
    }

    /** Like [canPlayer] and tells the player why the action was denied (rate limited). */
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

    /** Whether [player] may be inside [land] (DENY_VISITOR_ENTRY). Members, admins and bypassing players always may. */
    fun mayEnter(player: Player, land: Land?): Boolean {
        if (land == null) return true
        val banned = player.uniqueId in land.bans
        val closed = land.setting(de.quadrixyt.landclaim.model.LandSetting.DENY_VISITOR_ENTRY) &&
            land.role(player.uniqueId) == de.quadrixyt.landclaim.model.LandRole.VISITOR
        if (!banned && !closed) return true
        return isBypassing(player) || player.hasPermission(config().admin.managePermission)
    }

    // ---- Flags ---------------------------------------------------------------------------------------------------

    /** The flag value at [location]; wilderness uses the configured wilderness flags. Unsafe while not ready. */
    fun flag(location: Location, flag: LandFlag): Boolean = flag(landAt(location), flag)

    fun flag(block: Block, flag: LandFlag): Boolean = flag(landAt(block), flag)

    fun flag(land: Land?, flag: LandFlag): Boolean {
        if (state != ProtectionState.READY) return flag in SAFE_WHILE_LOCKED
        return if (land == null) permissions.wildernessFlag(flag) else permissions.flag(land, flag)
    }

    // ---- Cross-border mechanics ----------------------------------------------------------------------------------

    /**
     * Whether something originating at [source] may change [target]. Claimed targets accept changes only from the
     * same land (or another land of the same owner if `claims.trust-same-owner`). Unclaimed targets accept everything
     * unless `protection.protect-wilderness-from-claims` is set.
     */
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

    // ---- Actors --------------------------------------------------------------------------------------------------

    /** The player responsible for [entity]: the player, a projectile's shooter, TNT's igniter, a pet's owner, ... */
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

    /** Where a non-player cause comes from, e.g. the dispenser that shot a projectile. */
    fun origin(entity: Entity): Location = when (entity) {
        is Projectile -> (entity.shooter as? BlockProjectileSource)?.block?.location
            ?: (entity.shooter as? Entity)?.location
            ?: entity.origin
            ?: entity.location
        is TNTPrimed -> entity.origin ?: entity.location
        else -> entity.origin ?: entity.location
    }

    companion object {
        /** Flags that stay enabled while claims are not available. Destructive mechanics are switched off. */
        private val SAFE_WHILE_LOCKED = setOf(LandFlag.LIQUID_FLOW, LandFlag.HOPPERS, LandFlag.REDSTONE, LandFlag.MOB_SPAWNING)
    }
}
