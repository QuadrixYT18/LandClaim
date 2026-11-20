package de.quadrixyt.landclaim.permission

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import java.util.UUID

/**
 * Resolves what a player may do in a land. Order: owner, individual member permission, role permission, and finally
 * the VISITOR_INTERACTIONS flag, which can only grant the harmless interaction permissions to visitors.
 */
class LandPermissionService(private val config: () -> LandClaimConfig) {
    fun has(land: Land, player: UUID, permission: LandPermission): Boolean {
        val role = land.role(player)
        if (role == LandRole.OWNER) return true
        if (role != LandRole.VISITOR) land.memberPermissions[player]?.get(permission)?.let { return it }
        if (permission in rolePermissions(land, role)) return true
        return role == LandRole.VISITOR && permission in LandPermission.VISITOR_INTERACTIONS && flag(land, LandFlag.VISITOR_INTERACTIONS)
    }

    fun rolePermissions(land: Land, role: LandRole): Set<LandPermission> {
        if (role == LandRole.OWNER) return LandPermission.entries.toSet()
        val permissions = land.rolePermissions[role] ?: config().roleDefaults(role)
        return if (role == LandRole.VISITOR) permissions.filterNot { it.management }.toSet() else permissions
    }

    fun flag(land: Land, flag: LandFlag): Boolean = land.flags[flag] ?: config().flagDefault(flag)

    fun wildernessFlag(flag: LandFlag): Boolean = config().wildernessFlags[flag] ?: true

    /**
     * Whether [actor] may change the membership of [target]. Only the owner manages managers; managers need
     * MANAGE_MEMBERS and can only handle members below their own role.
     */
    fun canManageMember(land: Land, actor: UUID, target: UUID, newRole: LandRole?): Boolean {
        if (target == land.owner) return false
        val actorRole = land.role(actor)
        if (actorRole == LandRole.OWNER) return true
        if (!has(land, actor, LandPermission.MANAGE_MEMBERS)) return false
        val targetRole = land.role(target)
        if (targetRole.rank >= actorRole.rank) return false
        return newRole == null || newRole.rank < actorRole.rank
    }

    /** Whether [actor] may change a permission of [role]. Nobody can change the owner, managers only lower roles. */
    fun canEditRole(land: Land, actor: UUID, role: LandRole): Boolean {
        if (role == LandRole.OWNER) return false
        val actorRole = land.role(actor)
        if (actorRole == LandRole.OWNER) return true
        return has(land, actor, LandPermission.MANAGE_MEMBERS) && role.rank < actorRole.rank
    }
}
