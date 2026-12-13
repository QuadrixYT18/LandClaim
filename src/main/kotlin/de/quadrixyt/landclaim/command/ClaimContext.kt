package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.audit.AuditService
import de.quadrixyt.landclaim.audit.Inspector
import de.quadrixyt.landclaim.claim.BulkClaims
import de.quadrixyt.landclaim.claim.ClaimRules
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.InactivityService
import de.quadrixyt.landclaim.claim.LandActions
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.Selections
import de.quadrixyt.landclaim.claim.limit.ClaimLimitService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.integration.UpdateService
import de.quadrixyt.landclaim.land.LandPermissionService
import de.quadrixyt.landclaim.menu.LandMenus
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.protection.ProtectionEngine
import de.quadrixyt.landclaim.rollback.RollbackService
import de.quadrixyt.landclaim.teleport.Teleports
import de.quadrixyt.landclaim.visual.ClaimVisualizer
import de.quadrixyt.qavlen.paper.PaperScheduler
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

class ClaimContext(
    val lands: LandService,
    val claims: ClaimService,
    val limits: ClaimLimitService,
    val permissions: LandPermissionService,
    val actions: LandActions,
    val engine: ProtectionEngine,
    val menus: LandMenus,
    val visualizer: ClaimVisualizer,
    val rules: ClaimRules,
    val bulk: BulkClaims,
    val teleports: Teleports,
    val inspector: Inspector,
    val selections: Selections,
    val inactivity: InactivityService,
    val audit: AuditService,
    val rollback: RollbackService,
    val confirmations: Confirmations,
    val messages: Messages,
    val replies: Replies,
    val scheduler: PaperScheduler,
    val config: () -> LandClaimConfig,
    val updates: UpdateService,
    val reload: () -> String?,
    val status: (CommandSender) -> Unit,
) {
    fun showBorders(player: Player) {
        val settings = config().visualization
        if (!settings.showAfterClaim || visualizer.isShowing(player)) return
        scheduler.entity(player, { visualizer.show(player, settings.afterClaimDuration) })
    }
}
