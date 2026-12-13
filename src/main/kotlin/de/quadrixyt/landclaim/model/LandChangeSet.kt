package de.quadrixyt.landclaim.model

import de.quadrixyt.landclaim.audit.AuditRecord
import java.util.UUID

data class LandChangeSet(
    val upserts: List<Land> = emptyList(),
    val chunkInserts: Map<ChunkKey, UUID> = emptyMap(),
    val chunkMoves: Map<ChunkKey, Pair<UUID, UUID>> = emptyMap(),
    val chunkRemovals: Map<ChunkKey, UUID> = emptyMap(),
    val deletes: Set<UUID> = emptySet(),
    val audit: List<AuditRecord> = emptyList(),
) {
    val isEmpty: Boolean
        get() = upserts.isEmpty() && chunkInserts.isEmpty() && chunkMoves.isEmpty() && chunkRemovals.isEmpty() && deletes.isEmpty()
}
