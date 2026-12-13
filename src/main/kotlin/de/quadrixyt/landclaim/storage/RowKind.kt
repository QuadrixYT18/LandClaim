package de.quadrixyt.landclaim.storage

enum class RowKind {
    BLOCK,
    CONTAINER,

    ENTITY_SPAWN,

    ENTITY_REMOVE,
    ;

    fun inverse(): RowKind = when (this) {
        ENTITY_SPAWN -> ENTITY_REMOVE
        ENTITY_REMOVE -> ENTITY_SPAWN
        else -> this
    }
}
