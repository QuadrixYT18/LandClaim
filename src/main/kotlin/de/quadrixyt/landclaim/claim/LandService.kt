package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.SyncSettings
import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandChangeSet
import de.quadrixyt.landclaim.storage.AuditRepository
import de.quadrixyt.landclaim.storage.LandRepository
import de.quadrixyt.qavlen.storage.Database
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

class Mutation<T>(val changes: LandChangeSet, val value: T) {
    companion object {
        fun <T> none(value: T): Mutation<T> = Mutation(LandChangeSet(), value)
    }
}

class LandService(
    private val index: ClaimIndex,
    private val repository: LandRepository,
    private val auditRepository: AuditRepository,
    private val database: Database,
    private val logger: Logger,
    private val debug: () -> Boolean,
    private val sync: () -> SyncSettings,
) : AutoCloseable {
    @Volatile
    private var syncedUntil = 0L
    private var lastSyncPurge = 0L
    private val lands = ConcurrentHashMap<UUID, Land>()
    private val changes = java.util.concurrent.atomic.AtomicLong()

    // bumped on every change, so map integrations can tell when to redraw
    val revision: Long get() = changes.get()

    @Volatile
    private var mutationThread: Thread? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LandClaim-Mutations").also {
            it.isDaemon = true
            mutationThread = it
        }
    }

    fun land(id: UUID): Land? = lands[id]

    fun landAt(key: ChunkKey): Land? = index.landId(key)?.let(lands::get)

    fun landAt(world: UUID, chunkX: Int, chunkZ: Int): Land? = index.landId(world, chunkX, chunkZ)?.let(lands::get)

    fun all(): Collection<Land> = lands.values

    fun landsOf(owner: UUID): List<Land> = lands.values.filter { it.owner == owner }.sortedBy { it.createdAt }

    fun landsWithMember(player: UUID): List<Land> = lands.values.filter { player in it.members }.sortedBy { it.name }

    fun chunkCount(owner: UUID): Int = lands.values.sumOf { if (it.owner == owner) it.size else 0 }

    fun landCount(owner: UUID): Int = lands.values.count { it.owner == owner }

    fun load(): Int {
        // read before loading; notices written in between are just applied twice
        syncedUntil = repository.latestSyncId()
        val loaded = repository.loadAll()
        lands.clear()
        index.clear()
        for (land in loaded) {
            lands[land.id] = land
            for (chunk in land.chunks) {
                val key = ChunkKey.of(land.world, chunk)
                val existing = index.landId(key)
                check(existing == null) { "Chunk $key is assigned to $existing and ${land.id}" }
                index.put(key, land.id)
            }
        }
        return loaded.size
    }

    // all writes go through one thread: DB transaction first, memory only after commit
    fun <T> mutate(operation: () -> Mutation<T>): CompletableFuture<T> = CompletableFuture.supplyAsync({
        val mutation = operation()
        if (!mutation.changes.isEmpty) commit(mutation.changes)
        mutation.value
    }, executor)

    fun isMutationThread(): Boolean = Thread.currentThread() === mutationThread

    private fun commit(changes: LandChangeSet) {
        check(isMutationThread()) { "Land changes must run on the mutation thread" }
        val settings = sync()
        val versions = database.transaction { session ->
            repository.write(session, changes, auditRepository, { lands[it]?.version }, settings.serverId.takeIf { settings.enabled })
        }
        apply(changes.copy(upserts = changes.upserts.map { it.copy(version = versions[it.id] ?: it.version) }))
        if (debug()) {
            logger.info(
                "Committed land change: ${changes.upserts.size} upserts, ${changes.chunkInserts.size} claims, " +
                    "${changes.chunkMoves.size} moves, ${changes.chunkRemovals.size} removals, ${changes.deletes.size} deletes",
            )
        }
    }

    private fun apply(changes: LandChangeSet) {
        this.changes.incrementAndGet()
        changes.upserts.forEach { lands[it.id] = it }
        changes.chunkInserts.forEach { (chunk, land) -> index.put(chunk, land) }
        changes.chunkMoves.forEach { (chunk, move) -> index.put(chunk, move.second) }
        changes.chunkRemovals.forEach { (chunk, land) -> index.remove(chunk, land) }
        changes.deletes.forEach { lands.remove(it) }
    }

    fun pollSync(): CompletableFuture<Int> = CompletableFuture.supplyAsync({
        val settings = sync()
        val notices = repository.syncNotices(syncedUntil, settings.serverId)
        val now = System.currentTimeMillis()
        if (now - lastSyncPurge > 600_000) {
            lastSyncPurge = now
            repository.purgeSyncLog(now - settings.retention.toMillis())
        }
        if (notices.isEmpty()) return@supplyAsync 0
        val ids = notices.map { it.second }.toSet()
        val reloaded = repository.load(ids).associateBy { it.id }
        replace(ids, reloaded)
        syncedUntil = notices.last().first
        if (debug()) logger.info("Applied ${ids.size} land changes from other servers")
        ids.size
    }, executor)

    private fun replace(ids: Set<UUID>, stored: Map<UUID, Land>) {
        changes.incrementAndGet()
        for (id in ids) {
            val old = lands[id] ?: continue
            old.chunks.forEach { index.remove(ChunkKey.of(old.world, it), id) }
        }
        for (id in ids) {
            val land = stored[id]
            if (land == null) {
                lands.remove(id)
                continue
            }
            lands[id] = land
            land.chunks.forEach { index.put(ChunkKey.of(land.world, it), id) }
        }
    }

    override fun close() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                logger.warning("Land changes were still running on shutdown; pending changes were not written")
                executor.shutdownNow()
            }
        } catch (exception: InterruptedException) {
            logger.log(Level.WARNING, "Interrupted while waiting for land changes", exception)
            Thread.currentThread().interrupt()
        }
    }
}
