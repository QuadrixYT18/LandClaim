package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.MergeReport
import de.quadrixyt.landclaim.message.Messages
import org.bukkit.command.CommandSender

// lists what gets lost or differs when lands are merged
object MergeReports {
    fun send(sender: CommandSender, messages: Messages, report: MergeReport) {
        if (!report.hasDifferences) return
        messages.send(sender, "merge.report-header", "primary" to report.primary.name, "merged" to report.merged.joinToString { it.name })
        listOf(
            "merge.report-flags" to ("flags" to report.differingFlags.joinToString { it.name }),
            "merge.report-settings" to ("settings" to report.differingSettings.joinToString { it.name }),
            "merge.report-roles" to ("roles" to report.differingRoles.joinToString { it.name }),
            "merge.report-dropped" to ("players" to report.droppedMembers.keys.joinToString { Messages.name(it) }),
            "merge.report-conflicts" to ("players" to report.roleConflicts.joinToString { Messages.name(it) }),
            "merge.report-permissions" to ("players" to report.droppedMemberPermissions.joinToString { Messages.name(it) }),
        ).forEach { (key, placeholder) ->
            if (placeholder.second.isNotEmpty()) messages.send(sender, key, placeholder)
        }
    }
}
