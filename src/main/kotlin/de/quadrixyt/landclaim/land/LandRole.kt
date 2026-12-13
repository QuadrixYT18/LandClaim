package de.quadrixyt.landclaim.land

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
