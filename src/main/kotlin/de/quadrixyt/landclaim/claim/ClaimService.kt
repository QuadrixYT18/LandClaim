package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.audit.AuditRecord
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.config.MergeMemberPolicy
import de.quadrixyt.landclaim.model.ChunkKey
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandChangeSet
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

/** An expected refusal with a translation key. Thrown inside mutations, the transaction is never started. */
class LandRejection(val key: String, val placeholders: Map<String, Any?> = emptyMap()) : RuntimeException(key, null, false, false)

/** Outcome of a claim operation. */
sealed interface ClaimOutcome {
    data class Done(val key: String, val placeholders: Map<String, Any?>, val land: Land?, val report: MergeReport? = null) : ClaimOutcome

    /** The operation needs an explicit confirmation; nothing was changed. */
    data class Confirm(val key: String, val placeholders: Map<String, Any?>, val report: MergeReport? = null) : ClaimOutcome
}

data class Actor(val uuid: UUID?, val name: String) {
    companion object {
        val CONSOLE = Actor(null, "Console")
        val SYSTEM = Actor(null, "#landclaim")
    }
}

/**
 * Claim, unclaim, merge, split and transfer logic. Every method validates against the current state on the
 * mutation thread and produces one atomic change set.
 */
class ClaimService(
    private val lands: LandService,
    private val index: ClaimIndex,
    private val connectivity: LandConnectivityService,
    private val merges: LandMergeService,
    private val splits: LandSplitService,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) {
    fun claim(actor: Actor, owner: UUID, ownerName: String, chunk: ChunkKey, limits: Limits, confirmed: Boolean): CompletableFuture<ClaimOutcome> =
        lands.mutate {
            index.landId(chunk)?.let { existing ->
                val land = lands.land(existing)
                throw if (land?.owner == owner) LandRejection("claim.already-own") else LandRejection("claim.already-claimed", mapOf("owner" to land?.owner))
            }
            val adjacent = connectivity.adjacentLands(chunk.world, chunk.packed, owner)
            val usage = Usage(lands.landCount(owner), lands.chunkCount(owner))
            if (!limits.allowsChunks(usage.chunks + 1)) {
                throw LandRejection("limit.chunks-reached", mapOf("used" to usage.chunks, "limit" to limits.chunks))
            }
            val now = Instant.now()
            when {
                adjacent.isEmpty() -> {
                    if (!limits.allowsLands(usage.lands + 1)) {
                        throw LandRejection("limit.lands-reached", mapOf("used" to usage.lands, "limit" to limits.lands))
                    }
                    val land = Land(
                        id = UUID.randomUUID(),
                        owner = owner,
                        world = chunk.world,
                        name = defaultName(owner, ownerName),
                        createdAt = now,
                        anchor = chunk.packed,
                        chunks = setOf(chunk.packed),
                    )
                    Mutation(
                        LandChangeSet(
                            upserts = listOf(land),
                            chunkInserts = mapOf(chunk to land.id),
                            audit = listOf(record(actor, AuditAction.CLAIM, chunk, land.id, "new land '${land.name}'")),
                        ),
                        ClaimOutcome.Done("claim.created", mapOf("land" to land.name, "chunk" to "${chunk.x}, ${chunk.z}"), land),
                    )
                }
                adjacent.size == 1 -> {
                    val land = adjacent.first()
                    val updated = land.copy(chunks = land.chunks + chunk.packed)
                    Mutation(
                        LandChangeSet(
                            upserts = listOf(updated),
                            chunkInserts = mapOf(chunk to land.id),
                            audit = listOf(record(actor, AuditAction.CLAIM, chunk, land.id, "extended '${land.name}'")),
                        ),
                        ClaimOutcome.Done("claim.extended", mapOf("land" to land.name, "size" to updated.size), updated),
                    )
                }
                else -> {
                    val plan = merges.plan(adjacent, setOf(chunk.packed), config().claims.mergeMemberPolicy)
                    if (plan.report.hasDifferences && !confirmed) {
                        Mutation.none(
                            ClaimOutcome.Confirm(
                                "claim.confirm-merge",
                                mapOf("count" to adjacent.size, "primary" to plan.result.name),
                                plan.report,
                            ),
                        )
                    } else {
                        Mutation(
                            mergeChanges(plan, listOf(record(actor, AuditAction.CLAIM, chunk, plan.result.id, "merge claim")), actor, chunk)
                                .copy(chunkInserts = mapOf(chunk to plan.result.id)),
                            ClaimOutcome.Done(
                                "claim.merged",
                                mapOf("land" to plan.result.name, "count" to adjacent.size, "size" to plan.result.size),
                                plan.result,
                                plan.report,
                            ),
                        )
                    }
                }
            }
        }

    /**
     * Releases [chunk]. Removing a connecting chunk splits the land; a split that would exceed the owner's land limit
     * is refused unless [force] is set. Splits and deletions of lands with members need [confirmed].
     */
    fun unclaim(actor: Actor, chunk: ChunkKey, limits: Limits, force: Boolean, confirmed: Boolean): CompletableFuture<ClaimOutcome> =
        lands.mutate {
            val land = lands.landAt(chunk) ?: throw LandRejection("unclaim.not-claimed")
            if (!force && land.owner != actor.uuid) throw LandRejection("unclaim.not-owner")
            val remaining = land.chunks - chunk.packed
            if (remaining.isEmpty()) {
                if (land.members.isNotEmpty() && !confirmed) {
                    return@mutate Mutation.none(ClaimOutcome.Confirm("unclaim.confirm-delete", mapOf("land" to land.name, "members" to land.members.size)))
                }
                return@mutate Mutation(
                    LandChangeSet(
                        chunkRemovals = mapOf(chunk to land.id),
                        deletes = setOf(land.id),
                        audit = listOf(
                            record(actor, AuditAction.UNCLAIM, chunk, land.id, "last chunk"),
                            record(actor, AuditAction.LAND_DELETE, chunk, land.id, "'${land.name}' deleted"),
                        ),
                    ),
                    ClaimOutcome.Done("unclaim.deleted", mapOf("land" to land.name), null),
                )
            }
            val components = splits.components(remaining)
            if (components.size == 1) {
                val updated = land.copy(chunks = remaining, anchor = splits.anchorFor(remaining, land.anchor)).let { it.copy(home = it.validHome()) }
                return@mutate Mutation(
                    LandChangeSet(
                        upserts = listOf(updated),
                        chunkRemovals = mapOf(chunk to land.id),
                        audit = listOf(record(actor, AuditAction.UNCLAIM, chunk, land.id, null)),
                    ),
                    ClaimOutcome.Done("unclaim.done", mapOf("land" to land.name, "size" to updated.size), updated),
                )
            }
            val additional = components.size - 1
            val owned = lands.landCount(land.owner)
            if (!force && !limits.allowsLands(owned + additional)) {
                throw LandRejection("unclaim.split-limit", mapOf("parts" to components.size, "used" to owned, "limit" to limits.lands))
            }
            if (!confirmed) {
                return@mutate Mutation.none(ClaimOutcome.Confirm("unclaim.confirm-split", mapOf("land" to land.name, "parts" to components.size)))
            }
            val plan = splits.plan(land, remaining, Instant.now(), lands.landsOf(land.owner).map { it.name }.toSet(), config().claims.nameLimit)
            val moves = HashMap<ChunkKey, Pair<UUID, UUID>>()
            plan.created.forEach { created -> created.chunks.forEach { moves[ChunkKey.of(land.world, it)] = land.id to created.id } }
            Mutation(
                LandChangeSet(
                    upserts = listOf(plan.keeper) + plan.created,
                    chunkMoves = moves,
                    chunkRemovals = mapOf(chunk to land.id),
                    audit = listOf(record(actor, AuditAction.UNCLAIM, chunk, land.id, null)) + plan.created.map {
                        record(actor, AuditAction.SPLIT, ChunkKey.of(land.world, it.anchor), it.id, "split from ${land.id} '${land.name}'")
                    },
                ),
                ClaimOutcome.Done("unclaim.split", mapOf("land" to land.name, "parts" to components.size), plan.keeper),
            )
        }

    /** Deletes a whole land. */
    fun delete(actor: Actor, landId: UUID, force: Boolean): CompletableFuture<ClaimOutcome> = lands.mutate {
        val land = lands.land(landId) ?: throw LandRejection("land.not-found")
        if (!force && land.owner != actor.uuid) throw LandRejection("unclaim.not-owner")
        Mutation(
            LandChangeSet(
                chunkRemovals = land.chunks.associate { ChunkKey.of(land.world, it) to land.id },
                deletes = setOf(land.id),
                audit = listOf(record(actor, AuditAction.LAND_DELETE, land.anchorKey(), land.id, "'${land.name}' with ${land.size} chunks")),
            ),
            ClaimOutcome.Done("unclaim.deleted", mapOf("land" to land.name), null),
        )
    }

    /** Transfers a land. Lands of the new owner touching it are merged automatically. */
    fun transfer(actor: Actor, landId: UUID, newOwner: UUID, newOwnerName: String, targetLimits: Limits, force: Boolean): CompletableFuture<ClaimOutcome> =
        lands.mutate {
            val land = lands.land(landId) ?: throw LandRejection("land.not-found")
            if (!force && land.owner != actor.uuid) throw LandRejection("transfer.not-owner")
            if (land.owner == newOwner) throw LandRejection("transfer.same-owner")
            val adjacent = connectivity.adjacentLands(land.world, land.chunks, newOwner, land.id)
            val usage = Usage(lands.landCount(newOwner), lands.chunkCount(newOwner))
            if (!force && !targetLimits.allowsChunks(usage.chunks + land.size)) {
                throw LandRejection("transfer.target-chunks", mapOf("player" to newOwnerName, "limit" to targetLimits.chunks))
            }
            if (!force && !targetLimits.allowsLands(usage.lands + 1 - adjacent.size)) {
                throw LandRejection("transfer.target-lands", mapOf("player" to newOwnerName, "limit" to targetLimits.lands))
            }
            val transferred = land.copy(
                owner = newOwner,
                members = land.members - newOwner,
                memberPermissions = land.memberPermissions - newOwner,
                bans = land.bans - newOwner,
            )
            val audit = record(actor, AuditAction.TRANSFER, land.anchorKey(), land.id, "${land.owner} -> $newOwner")
            if (adjacent.isEmpty()) {
                Mutation(
                    LandChangeSet(upserts = listOf(transferred), audit = listOf(audit)),
                    ClaimOutcome.Done("transfer.done", mapOf("land" to land.name, "player" to newOwnerName), transferred),
                )
            } else {
                val plan = merges.plan(adjacent + transferred, emptySet(), config().claims.mergeMemberPolicy)
                Mutation(
                    mergeChanges(plan, listOf(audit), actor, land.anchorKey()),
                    ClaimOutcome.Done("transfer.merged", mapOf("land" to land.name, "player" to newOwnerName, "target" to plan.result.name), plan.result, plan.report),
                )
            }
        }

    /**
     * Changes metadata of a land (members, permissions, flags, settings, name). [change] runs on the mutation thread
     * with the current land and throws [LandRejection] when the change is not allowed.
     */
    fun modify(actor: Actor, landId: UUID, action: AuditAction, details: String, change: (Land) -> Land): CompletableFuture<Land> = lands.mutate {
        val land = lands.land(landId) ?: throw LandRejection("land.not-found")
        val updated = change(land)
        require(updated.id == land.id && updated.chunks == land.chunks && updated.world == land.world && updated.owner == land.owner) {
            "modify() must not change identity, owner or chunks"
        }
        if (updated == land) {
            Mutation.none(land)
        } else {
            Mutation(LandChangeSet(upserts = listOf(updated), audit = listOf(record(actor, action, land.anchorKey(), land.id, details))), updated)
        }
    }

    /**
     * Restores the invariant "one land = one side-connected component of one owner" after loading, for example after
     * manual database edits: disconnected lands are split, touching lands of the same owner are merged, empty lands
     * are removed. Returns the number of corrections.
     */
    fun repair(): CompletableFuture<Int> = lands.mutate {
        val empty = lands.all().filter { it.chunks.isEmpty() }
        empty.forEach { logger.warning("Removing land ${it.id} '${it.name}' without chunks") }
        Mutation(
            LandChangeSet(
                deletes = empty.map { it.id }.toSet(),
                audit = empty.map { record(Actor.SYSTEM, AuditAction.LAND_DELETE, it.anchorKey(), it.id, "repair: no chunks") },
            ),
            empty.size,
        )
    }.thenCompose { removed -> repeatSplits(removed, true) }.thenCompose { corrections -> repeatMerges(corrections) }

    private fun repeatSplits(count: Int, again: Boolean): CompletableFuture<Int> {
        if (!again) return CompletableFuture.completedFuture(count)
        return lands.mutate {
            val split = lands.all().firstOrNull { !connectivity.isConnected(it.chunks) } ?: return@mutate Mutation.none(false)
            val plan = splits.plan(split, split.chunks, Instant.now(), lands.landsOf(split.owner).map { it.name }.toSet(), config().claims.nameLimit)
            val moves = HashMap<ChunkKey, Pair<UUID, UUID>>()
            plan.created.forEach { created -> created.chunks.forEach { moves[ChunkKey.of(split.world, it)] = split.id to created.id } }
            logger.warning("Repairing land ${split.id}: its chunks form ${plan.created.size + 1} separate areas")
            Mutation(
                LandChangeSet(
                    upserts = listOf(plan.keeper) + plan.created,
                    chunkMoves = moves,
                    audit = listOf(record(Actor.SYSTEM, AuditAction.SPLIT, split.anchorKey(), split.id, "repair split")),
                ),
                true,
            )
        }.thenCompose { repeatSplits(count + if (it) 1 else 0, it) }
    }

    private fun repeatMerges(count: Int): CompletableFuture<Int> = lands.mutate {
        val group = touchingGroup() ?: return@mutate Mutation.none(false)
        val plan = merges.plan(group, emptySet(), MergeMemberPolicy.UNION)
        logger.warning("Repairing lands ${group.joinToString { it.id.toString() }}: they touch each other and are merged (${plan.report.describe()})")
        Mutation(mergeChanges(plan, emptyList(), Actor.SYSTEM, plan.result.anchorKey()), true)
    }.thenCompose { merged -> if (merged) repeatMerges(count + 1) else CompletableFuture.completedFuture(count) }

    /** Lands of one owner whose chunks share a side; null when the invariant holds. */
    private fun touchingGroup(): List<Land>? {
        for (land in lands.all()) {
            val touching = connectivity.adjacentLands(land.world, land.chunks, land.owner, land.id)
            if (touching.isNotEmpty()) return listOf(land) + touching
        }
        return null
    }

    private fun mergeChanges(plan: MergePlan, audit: List<AuditRecord>, actor: Actor, at: ChunkKey): LandChangeSet {
        val moves = HashMap<ChunkKey, Pair<UUID, UUID>>()
        plan.secondaries.forEach { secondary ->
            secondary.chunks.forEach { moves[ChunkKey.of(secondary.world, it)] = secondary.id to plan.result.id }
        }
        return LandChangeSet(
            upserts = listOf(plan.result),
            chunkMoves = moves,
            deletes = plan.secondaries.map { it.id }.toSet(),
            audit = audit + record(actor, AuditAction.MERGE, at, plan.result.id, plan.report.describe()),
        )
    }

    private fun defaultName(owner: UUID, ownerName: String): String {
        val taken = lands.landsOf(owner).map { it.name }.toSet()
        var number = taken.size + 1
        while (true) {
            val name = config().claims.defaultName.replace("{player}", ownerName).replace("{number}", number.toString()).take(config().claims.nameLimit)
            if (name !in taken) return name
            number++
        }
    }

    fun record(actor: Actor, action: AuditAction, chunk: ChunkKey, land: UUID?, details: String?): AuditRecord = AuditRecord(
        time = Instant.now(),
        actor = actor.uuid,
        actorName = actor.name,
        action = action,
        world = chunk.world,
        x = chunk.x shl 4,
        y = 0,
        z = chunk.z shl 4,
        landId = land,
        details = details,
    )

}
