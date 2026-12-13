package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.config.MergeMemberPolicy
import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.land.LandFlag
import de.quadrixyt.landclaim.land.LandPermissionService
import de.quadrixyt.landclaim.land.LandRole
import de.quadrixyt.landclaim.land.LandSetting
import java.util.UUID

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
