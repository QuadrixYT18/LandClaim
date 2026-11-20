package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.audit.AuditAction
import de.quadrixyt.landclaim.claim.Actor
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.LandRejection
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.model.Land
import de.quadrixyt.landclaim.model.LandFlag
import de.quadrixyt.landclaim.model.LandPermission
import de.quadrixyt.landclaim.model.LandRole
import de.quadrixyt.landclaim.model.LandSetting
import de.quadrixyt.landclaim.permission.LandPermissionService
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * Member, role, flag and setting changes shared by commands and menus. Every check runs again inside the mutation
 * with the current land, so a stale menu can never grant more than the player may do now.
 */
class LandActions(
    private val claims: ClaimService,
    private val permissions: LandPermissionService,
    private val config: () -> LandClaimConfig,
) {
    private val namePattern = Regex("""[\p{L}\p{N} _\-'.!&]+""")

    fun isAdmin(player: Player): Boolean = player.hasPermission(config().admin.managePermission)

    fun can(player: Player, land: Land, permission: LandPermission): Boolean = isAdmin(player) || permissions.has(land, player.uniqueId, permission)

    fun rename(player: Player, landId: UUID, name: String): CompletableFuture<Land> {
        val clean = name.trim().replace(Regex("""\s+"""), " ")
        if (clean.isEmpty() || clean.length > config().claims.nameLimit || !namePattern.matches(clean)) {
            return CompletableFuture.failedFuture(LandRejection("land.invalid-name", mapOf("max" to config().claims.nameLimit)))
        }
        val admin = isAdmin(player)
        return claims.modify(actor(player), landId, AuditAction.RENAME, "-> $clean") { land ->
            require(admin || permissions.has(land, player.uniqueId, LandPermission.MANAGE_SETTINGS))
            land.copy(name = clean)
        }
    }

    fun setMember(player: Player, landId: UUID, target: UUID, role: LandRole?): CompletableFuture<Land> {
        if (role == LandRole.OWNER || role == LandRole.VISITOR) return CompletableFuture.failedFuture(LandRejection("members.invalid-role"))
        val admin = isAdmin(player)
        return claims.modify(actor(player), landId, AuditAction.MEMBER, "$target -> ${role ?: "removed"}") { land ->
            if (target == land.owner) throw LandRejection("members.is-owner")
            if (!admin && !permissions.canManageMember(land, player.uniqueId, target, role)) throw LandRejection("members.no-permission")
            if (role == null) {
                if (target !in land.members) throw LandRejection("members.not-member")
                land.copy(members = land.members - target, memberPermissions = land.memberPermissions - target)
            } else {
                land.copy(members = land.members + (target to role))
            }
        }
    }

    /** Sets ([allowed] true/false) or resets (null) an individual permission of a member. */
    fun setMemberPermission(player: Player, landId: UUID, target: UUID, permission: LandPermission, allowed: Boolean?): CompletableFuture<Land> {
        val admin = isAdmin(player)
        return claims.modify(actor(player), landId, AuditAction.PERMISSION, "$target $permission=${allowed ?: "default"}") { land ->
            if (target !in land.members) throw LandRejection("members.not-member")
            if (!admin && !permissions.canManageMember(land, player.uniqueId, target, null)) throw LandRejection("members.no-permission")
            if (permission.management && allowed == true && land.role(player.uniqueId) != LandRole.OWNER && !admin) {
                throw LandRejection("members.owner-only")
            }
            val current = land.memberPermissions[target].orEmpty()
            val updated = if (allowed == null) current - permission else current + (permission to allowed)
            land.copy(memberPermissions = if (updated.isEmpty()) land.memberPermissions - target else land.memberPermissions + (target to updated))
        }
    }

    /** Grants or revokes a permission for a role; [reset] restores the configured defaults of the role. */
    fun setRolePermission(player: Player, landId: UUID, role: LandRole, permission: LandPermission?, allowed: Boolean, reset: Boolean = false): CompletableFuture<Land> {
        val admin = isAdmin(player)
        return claims.modify(actor(player), landId, AuditAction.PERMISSION, "role $role ${if (reset) "reset" else "$permission=$allowed"}") { land ->
            if (!admin && !permissions.canEditRole(land, player.uniqueId, role)) throw LandRejection("roles.no-permission")
            if (reset) return@modify land.copy(rolePermissions = land.rolePermissions - role)
            requireNotNull(permission)
            if (role == LandRole.VISITOR && permission.management) throw LandRejection("roles.visitor-management")
            if (permission.management && !admin && land.role(player.uniqueId) != LandRole.OWNER) throw LandRejection("members.owner-only")
            val current = permissions.rolePermissions(land, role)
            val updated = if (allowed) current + permission else current - permission
            land.copy(rolePermissions = land.rolePermissions + (role to updated))
        }
    }

    fun setFlag(player: Player, landId: UUID, flag: LandFlag, value: Boolean): CompletableFuture<Land> {
        val admin = isAdmin(player)
        if (!admin && !config().flagEditable(flag)) return CompletableFuture.failedFuture(LandRejection("flags.locked"))
        return claims.modify(actor(player), landId, AuditAction.FLAG, "$flag=$value") { land ->
            if (!admin && !permissions.has(land, player.uniqueId, LandPermission.MANAGE_FLAGS)) throw LandRejection("flags.no-permission")
            land.copy(flags = land.flags + (flag to value))
        }
    }

    fun setSetting(player: Player, landId: UUID, setting: LandSetting, value: Boolean): CompletableFuture<Land> {
        val admin = isAdmin(player)
        return claims.modify(actor(player), landId, AuditAction.SETTING, "$setting=$value") { land ->
            if (!admin && !permissions.has(land, player.uniqueId, LandPermission.MANAGE_SETTINGS)) throw LandRejection("settings.no-permission")
            land.copy(settings = land.settings + (setting to value))
        }
    }

    private fun actor(player: Player) = Actor(player.uniqueId, player.name)

    private fun require(condition: Boolean) {
        if (!condition) throw LandRejection("settings.no-permission")
    }
}
