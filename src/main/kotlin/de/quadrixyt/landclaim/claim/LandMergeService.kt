package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.MergeMemberPolicy
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.permission.LandPermissionService
import java.util.UUID

/** Differences between the primary land and the lands merged into it. Shown to the owner before and after merging. */
data class MergeReport(
    val primary: Land,
    val merged: List<Land>,
    val differingFlags: Set<LandFlag>,
    val differingSettings: Set<LandSetting>,
    val differingRoles: Set<LandRole>,
    /** Members of merged lands that are not kept (policy PRIMARY_ONLY). */
    val droppedMembers: Map<UUID, LandRole>,
    /** Members whose role differs; the primary land's role wins. */
    val roleConflicts: Set<UUID>,
    /** Individual permissions of merged lands that are discarded. */
    val droppedMemberPermissions: Set<UUID>,
) {
    val hasDifferences: Boolean
        get() = differingFlags.isNotEmpty() || differingSettings.isNotEmpty() || differingRoles.isNotEmpty() ||
            droppedMembers.isNotEmpty() || roleConflicts.isNotEmpty() || droppedMemberPermissions.isNotEmpty()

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

data class MergePlan(val result: Land, val secondaries: List<Land>, val report: MergeReport)

/**
 * Merges lands of one owner. The primary land is the oldest one (ties: lowest UUID); it keeps its id, name, anchor,
 * flags, settings and role permissions. Members are carried over according to [MergeMemberPolicy]; every
 * difference is reported so nothing is taken over or lost unnoticed.
 */
class LandMergeService(private val permissions: LandPermissionService) {
    fun plan(lands: Collection<Land>, extraChunks: Set<Long>, policy: MergeMemberPolicy): MergePlan {
        require(lands.isNotEmpty()) { "Nothing to merge" }
        require(lands.map { it.owner }.distinct().size == 1) { "Only lands of the same owner can be merged" }
        require(lands.map { it.world }.distinct().size == 1) { "Lands of different worlds are never merged" }
        val sorted = lands.sortedWith(Land.PRIMARY_ORDER)
        val primary = sorted.first()
        val secondaries = sorted.drop(1)

        val differingFlags = LandFlag.entries.filter { flag ->
            secondaries.any { permissions.flag(it, flag) != permissions.flag(primary, flag) }
        }.toSet()
        val differingSettings = LandSetting.entries.filter { setting ->
            secondaries.any { it.setting(setting) != primary.setting(setting) }
        }.toSet()
        val differingRoles = LandRole.CONFIGURABLE.filter { role ->
            secondaries.any { permissions.rolePermissions(it, role) != permissions.rolePermissions(primary, role) }
        }.toSet()

        val members = HashMap(primary.members)
        val memberPermissions = HashMap(primary.memberPermissions)
        val dropped = HashMap<UUID, LandRole>()
        val conflicts = HashSet<UUID>()
        val droppedPermissions = HashSet<UUID>()
        for (secondary in secondaries) {
            for ((player, role) in secondary.members) {
                val existing = members[player]
                when {
                    existing != null -> if (existing != role) conflicts += player
                    policy == MergeMemberPolicy.UNION -> members[player] = role
                    else -> dropped.merge(player, role) { a, b -> if (a.rank >= b.rank) a else b }
                }
            }
            for ((player, overrides) in secondary.memberPermissions) {
                if (memberPermissions[player] != overrides) droppedPermissions += player
            }
        }
        dropped.keys.removeAll(members.keys)

        // Bans are combined: a player banned from any merged part stays banned from the whole land.
        val bans = (primary.bans + secondaries.flatMap { it.bans }).filterTo(HashSet()) { it !in members }
        val result = primary.copy(
            bans = bans,
            chunks = primary.chunks + secondaries.flatMap { it.chunks } + extraChunks,
            members = members,
            memberPermissions = memberPermissions.filterKeys { it in members },
        )
        return MergePlan(
            result,
            secondaries,
            MergeReport(primary, secondaries, differingFlags, differingSettings, differingRoles, dropped, conflicts, droppedPermissions),
        )
    }
}
