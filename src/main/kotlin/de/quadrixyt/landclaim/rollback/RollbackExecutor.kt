package de.quadrixyt.landclaim.rollback

import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.storage.ContainerMode
import de.quadrixyt.landclaim.storage.EntryState
import de.quadrixyt.landclaim.storage.JobStatus
import de.quadrixyt.landclaim.storage.RollbackJob
import de.quadrixyt.landclaim.storage.RollbackRepository
import de.quadrixyt.landclaim.storage.RollbackRow
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.landclaim.audit.TileData
import de.quadrixyt.landclaim.storage.RowKind
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.LivingEntity
import org.bukkit.inventory.InventoryHolder
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.Container
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Executes persisted rollback jobs in bounded batches. Rows are read from the database asynchronously, grouped by
 * chunk, the chunk is loaded asynchronously and the changes are applied on the chunk's region thread. Results are
 * stored after every batch, so a job interrupted by a restart continues where it stopped.
 *
 * Safety rules:
 * - A block is only written when it still has exactly the state the newest rolled back entry left behind.
 * - Containers holding items are never replaced, so their contents are neither deleted nor duplicated.
 * - Items taken from a container are only put back if they can be confiscated from the online actor; otherwise
 *   the row is skipped. Items are never created out of nothing.
 */
class RollbackExecutor(
    private val server: Server,
    private val repository: RollbackRepository,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) {
    private val running = ConcurrentHashMap<Long, Boolean>()
    private val cancelled = ConcurrentHashMap.newKeySet<Long>()

    fun isRunning(jobId: Long): Boolean = running.containsKey(jobId)

    fun cancel(jobId: Long): Boolean = if (running.containsKey(jobId)) cancelled.add(jobId) else false

    /** Starts processing [job] in the background. [done] is called with the final job state. */
    fun start(job: RollbackJob, done: (RollbackJob) -> Unit) {
        if (running.putIfAbsent(job.id, true) != null) return
        scheduler.async { next(job, done) }
    }

    private fun next(job: RollbackJob, done: (RollbackJob) -> Unit) {
        try {
            if (job.id in cancelled) {
                repository.cancelPending(job)
                finish(job, JobStatus.CANCELLED, null, done)
                return
            }
            val settings = config().rollback
            val rows = repository.pending(job.id, settings.batchSize * 8)
            if (rows.isEmpty()) {
                finish(job, JobStatus.COMPLETED, null, done)
                return
            }
            val futures = rows.groupBy { ChunkRef(it.world, it.x shr 4, it.z shr 4) }.flatMap { (chunk, chunkRows) ->
                splitByPosition(chunkRows, settings.batchSize).map { batch -> applyInChunk(chunk, batch) }
            }
            CompletableFuture.allOf(*futures.toTypedArray()).whenComplete { _, _ ->
                scheduler.async {
                    try {
                        repository.complete(job, futures.flatMap { it.getNow(emptyList()) })
                        scheduler.asyncLater(Duration.ofMillis(settings.batchIntervalTicks * 50L)) { next(job, done) }
                    } catch (exception: RuntimeException) {
                        fail(job, exception, done)
                    }
                }
            }
        } catch (exception: RuntimeException) {
            fail(job, exception, done)
        }
    }

    private fun fail(job: RollbackJob, exception: RuntimeException, done: (RollbackJob) -> Unit) {
        logger.log(Level.SEVERE, "Rollback job #${job.id} failed; it will resume on the next start", exception)
        running.remove(job.id)
        done(job.copy(error = exception.message))
    }

    private fun finish(job: RollbackJob, status: JobStatus, error: String?, done: (RollbackJob) -> Unit) {
        repository.finish(job.id, status, error)
        running.remove(job.id)
        cancelled.remove(job.id)
        done(repository.job(job.id) ?: job)
    }

    /** Batches of at most [size] rows that never split the rows of one block position. */
    private fun splitByPosition(rows: List<RollbackRow>, size: Int): List<List<RollbackRow>> {
        val batches = ArrayList<List<RollbackRow>>()
        var current = ArrayList<RollbackRow>()
        rows.groupBy { Triple(it.x, it.y, it.z) }.values.forEach { group ->
            if (current.isNotEmpty() && current.size + group.size > size) {
                batches += current
                current = ArrayList()
            }
            current.addAll(group)
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    private data class ChunkRef(val world: UUID, val x: Int, val z: Int)

    private fun applyInChunk(chunk: ChunkRef, rows: List<RollbackRow>): CompletableFuture<List<RollbackRow>> {
        val world = server.getWorld(chunk.world) ?: return CompletableFuture.completedFuture(rows.map { it.result(EntryState.FAILED, "WORLD_MISSING") })
        val result = CompletableFuture<List<RollbackRow>>()
        world.getChunkAtAsync(chunk.x, chunk.z).whenComplete { loaded, error ->
            if (error != null) {
                result.complete(rows.map { it.result(EntryState.FAILED, "CHUNK_LOAD") })
                return@whenComplete
            }
            scheduler.at(Location(world, (chunk.x shl 4).toDouble(), 64.0, (chunk.z shl 4).toDouble())) {
                result.complete(
                    try {
                        apply(world, loaded, rows)
                    } catch (exception: RuntimeException) {
                        logger.log(Level.WARNING, "Rollback batch in chunk ${chunk.x},${chunk.z} failed", exception)
                        rows.map { it.result(EntryState.FAILED, "ERROR") }
                    },
                )
            }
        }
        return result
    }

    /** Runs on the region thread owning the chunk. */
    private fun apply(world: World, chunk: Chunk, rows: List<RollbackRow>): List<RollbackRow> {
        val results = ArrayList<RollbackRow>(rows.size)
        rows.filter { it.isBlock }.groupBy { Triple(it.x, it.y, it.z) }.values.forEach { group -> results += applyBlock(world, group.sortedBy { it.auditId }) }
        // Entities placed after blocks were restored, so hanging entities find their supporting block again.
        rows.filter { it.isEntity }.sortedBy { it.auditId }.forEach { results += applyEntity(world, chunk, it) }
        rows.filter { it.isContainer }.forEach { results += applyContainer(world, it) }
        return results
    }

    private fun applyEntity(world: World, chunk: Chunk, row: RollbackRow): RollbackRow {
        val target = row.target ?: return row.result(EntryState.FAILED, "NO_DATA")
        return when (row.kind) {
            RowKind.ENTITY_SPAWN -> {
                val snapshot = try {
                    server.entityFactory.createEntitySnapshot(target)
                } catch (exception: IllegalArgumentException) {
                    return row.result(EntryState.FAILED, "INVALID_SNAPSHOT")
                }
                val entity = snapshot.createEntity(Location(world, row.x + 0.5, row.y.toDouble(), row.z + 0.5))
                strip(entity)
                row.copy(state = EntryState.APPLIED, previous = entity.uniqueId.toString(), reason = null)
            }
            RowKind.ENTITY_REMOVE -> {
                val uuid = runCatching { UUID.fromString(target) }.getOrNull() ?: return row.result(EntryState.FAILED, "INVALID_UUID")
                val entity = chunk.entities.firstOrNull { it.uniqueId == uuid } ?: server.getEntity(uuid)
                    ?: return row.result(EntryState.SKIPPED, "ENTITY_GONE")
                if (holdsItems(entity)) return row.result(EntryState.SKIPPED, "ENTITY_HAS_ITEMS")
                val snapshot = entity.createSnapshot()?.asString
                entity.remove()
                row.copy(state = EntryState.APPLIED, previous = snapshot, reason = null)
            }
            else -> row.result(EntryState.FAILED, "NO_MODE")
        }
    }

    /**
     * Restored entities come back without inventories and equipment: those items dropped when the entity was killed
     * or broken, so restoring them would duplicate items. Living entities get full health.
     */
    private fun strip(entity: Entity) {
        entity.fireTicks = 0
        if (entity is LivingEntity) {
            entity.equipment?.clear()
            entity.getAttribute(Attribute.MAX_HEALTH)?.value?.let { entity.health = it }
        }
        if (entity is ItemFrame) entity.setItem(null)
        if (entity is InventoryHolder) entity.inventory.clear()
    }

    private fun holdsItems(entity: Entity): Boolean = when {
        entity is ItemFrame -> entity.item.type != Material.AIR
        entity is InventoryHolder && entity.inventory.contents.any { it != null && !it.type.isAir } -> true
        entity is LivingEntity -> entity.equipment?.armorContents?.any { it != null && !it.type.isAir } == true ||
            entity.equipment?.itemInMainHand?.type?.isAir == false || entity.equipment?.itemInOffHand?.type?.isAir == false
        else -> false
    }

    private fun applyBlock(world: World, group: List<RollbackRow>): List<RollbackRow> {
        val first = group.first()
        val last = group.last()
        val block = world.getBlockAt(first.x, first.y, first.z)
        val current = block.blockData.asString
        val target = first.target ?: return group.map { it.result(EntryState.FAILED, "NO_DATA") }
        if (current == target) return group.map { it.result(EntryState.SKIPPED, "ALREADY_RESTORED") }
        if (last.expected != null && current != last.expected) return group.map { it.result(EntryState.SKIPPED, "CHANGED_SINCE") }
        val state = block.getState(false)
        if (TileData.losesContents(state)) return group.map { it.result(EntryState.SKIPPED, "CONTAINER_NOT_EMPTY") }
        val data = try {
            server.createBlockData(target)
        } catch (exception: IllegalArgumentException) {
            return group.map { it.result(EntryState.FAILED, "INVALID_DATA") }
        }
        val previousTile = TileData.capture(state)
        block.setBlockData(data, false)
        first.targetTile?.let { tile ->
            try {
                TileData.apply(block, tile)
            } catch (exception: RuntimeException) {
                logger.log(Level.WARNING, "Could not restore block entity data at ${block.x},${block.y},${block.z}", exception)
            }
        }
        return group.map { it.copy(state = EntryState.APPLIED, previous = current, previousTile = previousTile, reason = null) }
    }

    private fun applyContainer(world: World, row: RollbackRow): RollbackRow {
        val block: Block = world.getBlockAt(row.x, row.y, row.z)
        val inventory: Inventory = (block.getState(false) as? Container)?.inventory ?: return row.result(EntryState.SKIPPED, "NO_CONTAINER")
        val item = row.item?.let { runCatching { AuditService.decode(it) }.getOrNull() } ?: return row.result(EntryState.FAILED, "INVALID_ITEM")
        val actor = row.actor?.let(server::getPlayer)
        return when (row.containerMode) {
            ContainerMode.TAKE_OUT -> {
                val removed = remove(inventory, item, row.amount)
                if (removed == 0) row.result(EntryState.SKIPPED, "ITEMS_GONE") else row.copy(state = EntryState.APPLIED, amount = removed, reason = null)
            }
            ContainerMode.PUT_BACK -> {
                if (actor == null) return row.result(EntryState.SKIPPED, "ACTOR_OFFLINE")
                val confiscated = remove(actor.inventory, item, row.amount)
                if (confiscated == 0) return row.result(EntryState.SKIPPED, "ACTOR_HAS_NO_ITEMS")
                val leftover = add(inventory, item, confiscated)
                if (leftover > 0) add(actor.inventory, item, leftover).let { rest -> if (rest > 0) dropAt(actor.location, item, rest) }
                val moved = confiscated - leftover
                if (moved == 0) row.result(EntryState.SKIPPED, "CONTAINER_FULL") else row.copy(state = EntryState.APPLIED, amount = moved, reason = null)
            }
            ContainerMode.RESTORE_INTO -> {
                val leftover = add(inventory, item, row.amount)
                if (leftover > 0) dropAt(block.location.add(0.5, 1.0, 0.5), item, leftover)
                row.copy(state = EntryState.APPLIED, reason = null)
            }
            ContainerMode.RETURN_TO_ACTOR -> {
                if (actor == null) return row.result(EntryState.SKIPPED, "ACTOR_OFFLINE")
                val removed = remove(inventory, item, row.amount)
                if (removed == 0) return row.result(EntryState.SKIPPED, "ITEMS_GONE")
                val rest = add(actor.inventory, item, removed)
                if (rest > 0) dropAt(actor.location, item, rest)
                row.copy(state = EntryState.APPLIED, amount = removed, reason = null)
            }
            null -> row.result(EntryState.FAILED, "NO_MODE")
        }
    }

    /** Removes up to [amount] items similar to [item] and returns how many were removed. */
    private fun remove(inventory: Inventory, item: ItemStack, amount: Int): Int {
        var remaining = amount
        val contents = inventory.contents
        for (slot in contents.indices) {
            val stack = contents[slot] ?: continue
            if (!stack.isSimilar(item)) continue
            val take = minOf(remaining, stack.amount)
            if (take == stack.amount) inventory.setItem(slot, null) else inventory.setItem(slot, stack.clone().apply { this.amount -= take })
            remaining -= take
            if (remaining == 0) break
        }
        return amount - remaining
    }

    /** Adds [amount] items and returns how many did not fit. */
    private fun add(inventory: Inventory, item: ItemStack, amount: Int): Int {
        var remaining = amount
        var leftover = 0
        while (remaining > 0) {
            val stack = item.asQuantity(minOf(remaining, item.maxStackSize))
            remaining -= stack.amount
            leftover += inventory.addItem(stack).values.sumOf { it.amount }
        }
        return leftover
    }

    private fun dropAt(location: Location, item: ItemStack, amount: Int) {
        var remaining = amount
        while (remaining > 0) {
            val stack = item.asQuantity(minOf(remaining, item.maxStackSize))
            remaining -= stack.amount
            location.world.dropItemNaturally(location, stack)
        }
    }

    private fun RollbackRow.result(state: EntryState, reason: String): RollbackRow = copy(state = state, reason = reason)
}
