package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.land.LandSetting
import java.util.UUID

data class MergeReport(
    val primary: Land,
    val merged: List<Land>,
    val differingFlags: Set<LandFlag>,
    val differingSettings: Set<LandSetting>,
    val differingRoles: Set<LandRole>,
    val droppedMembers: Map<UUID, LandRole>,
    val roleConflicts: Set<UUID>,
    val droppedMemberPermissions: Set<UUID>,
) {
    val hasDifferences: Boolean
        get() = differingFlags.isNotEmpty() ||
            differingSettings.isNotEmpty() ||
            differingRoles.isNotEmpty() ||
            droppedMembers.isNotEmpty() ||
            roleConflicts.isNotEmpty() ||
            droppedMemberPermissions.isNotEmpty()

    fun describe(): String = buildList {
        add("primary=${primary.name}(${primary.id})")
        add("merged=${merged.joinToString { "${it.name}(${it.id})" }}")
        if (differingFlags.isNotEmpty()) add("flags=${differingFlags.joinToString()}")
        if (differingSettings.isNotEmpty()) add("settings=${differingSettings.joinToString()}")
        if (differingRoles.isNotEmpty()) add("roles=${differingRoles.joinToString()}")
        if (droppedMembers.isNotEmpty()) add("dropped-members=${droppedMembers.keys.joinToString()}")
        if (roleConflicts.isNotEmpty()) add("role-conflicts=${roleConflicts.joinToString()}")
    }.joinToString("; ")
}
