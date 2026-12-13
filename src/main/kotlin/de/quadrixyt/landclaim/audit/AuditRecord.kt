package de.quadrixyt.landclaim.audit

import java.time.Instant
import java.util.UUID

enum class Restorability {
    FULL,

    PARTIAL,

    NONE,
}

enum class AuditAction(val restorability: Restorability, val world: Boolean = true) {
    BLOCK_PLACE(Restorability.FULL),
    BLOCK_BREAK(Restorability.FULL),
    EXPLOSION(Restorability.FULL),
    LIQUID_PLACE(Restorability.FULL),
    LIQUID_REMOVE(Restorability.FULL),
    LIQUID_FLOW(Restorability.FULL),
    CONTAINER_ADD(Restorability.FULL),
    CONTAINER_REMOVE(Restorability.FULL),
    ENTITY_KILL(Restorability.PARTIAL),
    ENTITY_PLACE(Restorability.FULL),
    ENTITY_REMOVE(Restorability.PARTIAL),
    CLAIM(Restorability.NONE, world = false),
    UNCLAIM(Restorability.NONE, world = false),
    MERGE(Restorability.NONE, world = false),
    SPLIT(Restorability.NONE, world = false),
    LAND_DELETE(Restorability.NONE, world = false),
    TRANSFER(Restorability.NONE, world = false),
    RENAME(Restorability.NONE, world = false),
    MEMBER(Restorability.NONE, world = false),
    PERMISSION(Restorability.NONE, world = false),
    FLAG(Restorability.NONE, world = false),
    SETTING(Restorability.NONE, world = false),
    ROLLBACK(Restorability.NONE, world = false),
    ;

    val blockChange: Boolean get() = this in BLOCK_ACTIONS

    val containerChange: Boolean get() = this == CONTAINER_ADD || this == CONTAINER_REMOVE

    val entityChange: Boolean get() = this == ENTITY_KILL || this == ENTITY_PLACE || this == ENTITY_REMOVE

    companion object {
        val BLOCK_ACTIONS = setOf(BLOCK_PLACE, BLOCK_BREAK, EXPLOSION, LIQUID_PLACE, LIQUID_REMOVE, LIQUID_FLOW)
        val ROLLBACKABLE = BLOCK_ACTIONS + setOf(CONTAINER_ADD, CONTAINER_REMOVE, ENTITY_KILL, ENTITY_PLACE, ENTITY_REMOVE)
    }
}

data class AuditRecord(
    val time: Instant,
    val actor: UUID?,
    val actorName: String,
    val action: AuditAction,
    val world: UUID?,
    val x: Int = 0,
    val y: Int = 0,
    val z: Int = 0,
    val landId: UUID? = null,
    val before: String? = null,
    val after: String? = null,
    val item: String? = null,
    val amount: Int = 0,
    val restorability: Restorability = action.restorability,
    val details: String? = null,
    val beforeTile: String? = null,
)

data class AuditEntry(val id: Long, val record: AuditRecord, val rolledBackBy: Long?)
