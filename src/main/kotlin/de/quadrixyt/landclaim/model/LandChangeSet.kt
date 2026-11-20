package de.quadrixyt.landclaim.model

import de.quadrixyt.landclaim.audit.AuditRecord
import java.util.UUID

/**
 * Every change to lands and chunks is expressed as one change set, which is written in a single database
 * transaction and only then applied to memory. Chunk operations carry their expected previous owner, so a
 * conflicting concurrent change makes the transaction fail instead of overwriting data.
 */
data class LandChangeSet(
    /** Lands to insert or to replace completely (metadata, members, permissions, flags, settings). */
    val upserts: List<Land> = emptyList(),
    /** Newly claimed chunks with their land. Fails on a unique-key violation. */
    val chunkInserts: Map<ChunkKey, UUID> = emptyMap(),
    /** Chunks moving from one land to another: chunk to (expected current land, new land). */
    val chunkMoves: Map<ChunkKey, Pair<UUID, UUID>> = emptyMap(),
    /** Chunks released, with their expected current land. */
    val chunkRemovals: Map<ChunkKey, UUID> = emptyMap(),
    /** Lands removed after their chunks were moved or removed. */
    val deletes: Set<UUID> = emptySet(),
    val audit: List<AuditRecord> = emptyList(),
) {
    val isEmpty: Boolean
        get() = upserts.isEmpty() && chunkInserts.isEmpty() && chunkMoves.isEmpty() && chunkRemovals.isEmpty() && deletes.isEmpty()
}
