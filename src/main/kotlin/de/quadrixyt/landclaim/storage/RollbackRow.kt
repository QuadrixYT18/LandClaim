package de.quadrixyt.landclaim.storage

import java.util.UUID

data class RollbackRow(
    val jobId: Long,
    val auditId: Long,
    val state: EntryState,
    val world: UUID,
    val x: Int,
    val y: Int,
    val z: Int,
    val target: String?,
    val expected: String?,
    val previous: String?,
    val item: String?,
    val amount: Int,
    val containerMode: ContainerMode?,
    val actor: UUID?,
    val reason: String? = null,
    val kind: RowKind = if (containerMode != null) RowKind.CONTAINER else RowKind.BLOCK,
    val targetTile: String? = null,
    val previousTile: String? = null,
) {
    val isContainer: Boolean get() = kind == RowKind.CONTAINER

    val isEntity: Boolean get() = kind == RowKind.ENTITY_SPAWN || kind == RowKind.ENTITY_REMOVE

    val isBlock: Boolean get() = kind == RowKind.BLOCK
}
