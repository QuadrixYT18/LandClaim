package de.quadrixyt.landclaim.model

/** Standard roles, ordered from most to least privileged. */
enum class LandRole(val rank: Int) {
    OWNER(3),
    MANAGER(2),
    MEMBER(1),
    VISITOR(0),
    ;

    fun atLeast(other: LandRole): Boolean = rank >= other.rank

    companion object {
        /** Roles that can be assigned to members. OWNER is implied by ownership, VISITOR by absence. */
        val ASSIGNABLE = listOf(MANAGER, MEMBER)

        /** Roles whose permissions can be configured per land. */
        val CONFIGURABLE = listOf(MANAGER, MEMBER, VISITOR)
    }
}

/** Actions a player can perform inside a land. */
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
        /** Permissions a visitor can receive through the VISITOR_INTERACTIONS flag. Never building or management. */
        val VISITOR_INTERACTIONS = setOf(DOORS, INTERACT, REDSTONE)
    }
}

/** Environment and gameplay switches of a land. Flags never grant building or management rights. */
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

/** Per-land settings. */
enum class LandSetting(val default: Boolean) {
    /** Shows the land name in the action bar when entering. */
    ENTRY_NOTIFICATIONS(true),

    /** Non-members may see the member list in /claim info. */
    PUBLIC_MEMBER_LIST(false),

    /** Parts split off this land keep its members. Otherwise only the owner remains. */
    INHERIT_MEMBERS_ON_SPLIT(true),

    /** Visitors cannot enter the land (walking, riding, ender pearls, chorus fruit). */
    DENY_VISITOR_ENTRY(false),

    /** Other players may teleport to the land's home with /claim visit. */
    PUBLIC_VISITS(false),
}
