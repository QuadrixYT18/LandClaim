package de.quadrixyt.landclaim.land

enum class LandPermission(val management: Boolean = false) {
    BUILD,
    BREAK,
    CONTAINER,
    REDSTONE,
    DOORS,
    INTERACT,
    ENTITIES,
    MANAGE_MEMBERS(management = true),
    MANAGE_FLAGS(management = true),
    MANAGE_SETTINGS(management = true),
    ;

    companion object {
        val VISITOR_INTERACTIONS = setOf(DOORS, INTERACT, REDSTONE)
    }
}
