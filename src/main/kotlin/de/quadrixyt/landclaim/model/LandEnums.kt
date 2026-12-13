package de.quadrixyt.landclaim.model

enum class LandRole(val rank: Int) {
    OWNER(3),
    MANAGER(2),
    MEMBER(1),
    VISITOR(0),
    ;

    fun atLeast(other: LandRole): Boolean = rank >= other.rank

    companion object {
        val ASSIGNABLE = listOf(MANAGER, MEMBER)

        val CONFIGURABLE = listOf(MANAGER, MEMBER, VISITOR)
    }
}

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

enum class LandFlag {
    PVP,
    EXPLOSIONS,
    MOB_GRIEFING,
    FIRE_SPREAD,
    LIQUID_FLOW,
    HOPPERS,
    REDSTONE,
    MOB_SPAWNING,
    VISITOR_INTERACTIONS,
    CROP_TRAMPLE,
}

enum class LandSetting(val default: Boolean) {
    ENTRY_NOTIFICATIONS(true),

    PUBLIC_MEMBER_LIST(false),

    INHERIT_MEMBERS_ON_SPLIT(true),

    DENY_VISITOR_ENTRY(false),

    PUBLIC_VISITS(false),
}
