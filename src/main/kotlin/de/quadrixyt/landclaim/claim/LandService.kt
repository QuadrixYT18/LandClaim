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

/** Result of a mutation: the change set to persist and the value returned to the caller. */
class Mutation<T>(val changes: LandChangeSet, val value: T) {
    companion object {
        /** A mutation that changes nothing, for example a rejected request. */
        fun <T> none(value: T): Mutation<T> = Mutation(LandChangeSet(), value)
    }
}

/**
 * Owns the in-memory land state. All changes run one after another on a dedicated mutation thread: the operation
 * reads the current state, the resulting change set is committed in one database transaction, and only after a
 * successful commit is memory updated. A failed transaction leaves memory untouched, so protection keeps using the
 * last consistent state.
 */
class LandService(
    private val index: ClaimIndex,
    private val repository: LandRepository,
    private val auditRepository: AuditRepository,
    private val database: Database,
    private val logger: Logger,
    private val debug: () -> Boolean,
    private val sync: () -> SyncSettings,
) : AutoCloseable {
    /** Last change notice of other servers that was applied. */
    @Volatile
    private var syncedUntil = 0L
    private var lastSyncPurge = 0L
    private val lands = ConcurrentHashMap<UUID, Land>()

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

    /** Loads every land synchronously. Called once on startup before protection is enabled. */
    fun load(): Int {
        // Taken before loading: notices written meanwhile are applied again, which is harmless.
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

    /**
     * Runs [operation] on the mutation thread. The operation must only read state and return the change set; it must
     * not touch the world or players. The returned future completes on the mutation thread.
     */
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

    /** Applies a committed change set. New and changed lands become visible before chunks point to them. */
    private fun apply(changes: LandChangeSet) {
        changes.upserts.forEach { lands[it.id] = it }
        changes.chunkInserts.forEach { (chunk, land) -> index.put(chunk, land) }
        changes.chunkMoves.forEach { (chunk, move) -> index.put(chunk, move.second) }
        changes.chunkRemovals.forEach { (chunk, land) -> index.remove(chunk, land) }
        changes.deletes.forEach { lands.remove(it) }
    }

    /**
     * Applies changes other servers made to the shared database. Runs on the mutation thread, so it never interleaves
     * with a local change. Every changed land is reloaded completely from the database.
     */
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

    /** Replaces [ids] by their stored state; ids missing from [stored] were deleted elsewhere. */
    private fun replace(ids: Set<UUID>, stored: Map<UUID, Land>) {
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
