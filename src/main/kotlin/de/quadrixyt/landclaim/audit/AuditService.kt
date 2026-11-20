package de.quadrixyt.landclaim.audit

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.AuditScope
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.storage.AuditQuery
import de.quadrixyt.landclaim.storage.AuditRepository
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.storage.Database
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Location
import org.bukkit.block.BlockState
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Collects audit records from game threads and writes them asynchronously in batches. Recording never blocks and
 * never touches the database; if the database is unavailable, records wait in a bounded queue and are retried.
 */
class AuditService(
    private val repository: AuditRepository,
    private val database: Database,
    private val lands: LandService,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) : AutoCloseable {
    private val queue = LinkedBlockingDeque<AuditRecord>()
    private val flushing = AtomicBoolean()
    private val dropped = AtomicLong()
    private var flushTask: ScheduledTask? = null
    private var purgeTask: ScheduledTask? = null

    fun start() {
        val settings = config().audit
        flushTask = scheduler.asyncTimer(settings.flushInterval, settings.flushInterval) { flush() }
        purgeTask = scheduler.asyncTimer(Duration.ofMinutes(5), Duration.ofHours(6)) { purge() }
    }

    val enabled: Boolean get() = config().audit.enabled

    /** Whether changes at this position are logged with the configured scope. */
    fun inScope(location: Location): Boolean = inScope(location.world.uid, location.blockX, location.blockZ)

    fun inScope(world: UUID, x: Int, z: Int): Boolean =
        enabled && (config().audit.scope == AuditScope.EVERYWHERE || lands.landAt(world, x shr 4, z shr 4) != null)

    fun record(record: AuditRecord) {
        if (!enabled) return
        queue.offerLast(record)
        val max = config().audit.maxQueue
        while (queue.size > max) {
            if (queue.pollFirst() != null && dropped.incrementAndGet() % 1000 == 1L) {
                logger.warning("Audit queue is full ($max entries); oldest entries are dropped. Is the database reachable?")
            }
        }
    }

    /** Logs a block change. [before] is captured before the change, [afterData] is the resulting block data. */
    fun block(actor: ActorInfo, action: AuditAction, before: BlockState, afterData: String) {
        val beforeData = before.blockData.asString
        if (beforeData == afterData || !inScope(before.location)) return
        record(
            AuditRecord(
                time = Instant.now(),
                actor = actor.uuid,
                actorName = actor.name,
                action = action,
                world = before.world.uid,
                x = before.x,
                y = before.y,
                z = before.z,
                landId = lands.landAt(before.world.uid, before.x shr 4, before.z shr 4)?.id,
                before = beforeData,
                after = afterData,
                beforeTile = TileData.capture(before),
                restorability = if (TileData.losesContents(before)) Restorability.PARTIAL else action.restorability,
            ),
        )
    }

    fun container(actor: Player, location: Location, item: ItemStack, delta: Int) =
        container(ActorInfo.of(actor), location, item, delta, null)

    /** [restorability] overrides the default, e.g. NONE for automated hopper transfers. */
    fun container(actor: ActorInfo, location: Location, item: ItemStack, delta: Int, restorability: Restorability?) {
        if (delta == 0 || !inScope(location)) return
        val single = item.asOne()
        val action = if (delta > 0) AuditAction.CONTAINER_ADD else AuditAction.CONTAINER_REMOVE
        record(
            AuditRecord(
                time = Instant.now(),
                actor = actor.uuid,
                actorName = actor.name,
                action = action,
                world = location.world.uid,
                x = location.blockX,
                y = location.blockY,
                z = location.blockZ,
                landId = lands.landAt(location.world.uid, location.blockX shr 4, location.blockZ shr 4)?.id,
                item = encode(single),
                amount = kotlin.math.abs(delta),
                details = single.type.name,
                restorability = restorability ?: action.restorability,
            ),
        )
    }

    fun entity(actor: ActorInfo, action: AuditAction, entity: Entity) {
        if (!config().audit.logEntities || !inScope(entity.location)) return
        val location = entity.location
        record(
            AuditRecord(
                time = Instant.now(),
                actor = actor.uuid,
                actorName = actor.name,
                action = action,
                world = location.world.uid,
                x = location.blockX,
                y = location.blockY,
                z = location.blockZ,
                landId = lands.landAt(location.world.uid, location.blockX shr 4, location.blockZ shr 4)?.id,
                before = if (action == AuditAction.ENTITY_PLACE) null else entity.createSnapshot()?.asString,
                after = if (action == AuditAction.ENTITY_PLACE) entity.uniqueId.toString() else null,
                details = entity.type.name + (entity.customName()?.let { " (named)" } ?: ""),
                restorability = when {
                    action == AuditAction.ENTITY_PLACE -> Restorability.FULL
                    entity is Player -> Restorability.NONE
                    else -> Restorability.PARTIAL
                },
            ),
        )
    }

    fun query(filter: AuditQuery): CompletableFuture<List<AuditEntry>> = database.transactionAsync { repository.query(it, filter) }

    fun flush() {
        if (!flushing.compareAndSet(false, true)) return
        try {
            val batchSize = config().audit.batchSize
            while (queue.isNotEmpty()) {
                val batch = ArrayList<AuditRecord>(batchSize)
                queue.drainTo(batch, batchSize)
                if (batch.isEmpty()) return
                try {
                    repository.insert(batch)
                } catch (exception: RuntimeException) {
                    // Put the batch back in its original order and try again on the next run.
                    batch.asReversed().forEach(queue::offerFirst)
                    logger.log(Level.WARNING, "Could not write ${batch.size} audit entries; retrying later: ${exception.message}")
                    return
                }
            }
        } finally {
            flushing.set(false)
        }
    }

    private fun purge() {
        try {
            val before = Instant.now().minus(Duration.ofDays(config().audit.retentionDays.toLong()))
            var total = 0
            do {
                val removed = repository.purge(before)
                total += removed
            } while (removed > 0)
            if (total > 0) logger.info("Removed $total audit entries older than ${config().audit.retentionDays} days")
        } catch (exception: RuntimeException) {
            logger.log(Level.WARNING, "Audit retention cleanup failed", exception)
        }
    }

    override fun close() {
        flushTask?.cancel()
        purgeTask?.cancel()
        // Wait for a running flush, then write the rest synchronously.
        while (!flushing.compareAndSet(false, true)) Thread.onSpinWait()
        flushing.set(false)
        flush()
        if (queue.isNotEmpty()) logger.warning("${queue.size} audit entries could not be written on shutdown")
    }

    companion object {
        fun encode(item: ItemStack): String = Base64.getEncoder().encodeToString(item.serializeAsBytes())

        fun decode(data: String): ItemStack = ItemStack.deserializeBytes(Base64.getDecoder().decode(data))
    }
}

/** Who caused a change: a player, an entity type or the environment. */
data class ActorInfo(val uuid: UUID?, val name: String) {
    companion object {
        fun of(player: Player) = ActorInfo(player.uniqueId, player.name)

        fun of(entity: Entity?): ActorInfo = when (entity) {
            null -> ENVIRONMENT
            is Player -> of(entity)
            else -> ActorInfo(null, "#" + entity.type.name.lowercase())
        }

        fun environment(cause: String) = ActorInfo(null, "#" + cause.lowercase())

        val ENVIRONMENT = ActorInfo(null, "#environment")
    }
}

