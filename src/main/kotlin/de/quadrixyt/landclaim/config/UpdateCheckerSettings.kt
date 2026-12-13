package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.updater.UpdateChannel
import java.time.Duration

data class UpdateCheckerSettings(
    val enabled: Boolean = true,
    val source: UpdateSource = UpdateSource.GITHUB,
    @Comment("Modrinth project id/slug, GitHub owner/repository or Hangar project.")
    val project: String = "QuadrixYT18/LandClaim",
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val interval: Duration = Duration.ofHours(6),
    @Comment("Tell players with landclaim.admin.update about new versions when they join.")
    val notifyAdmins: Boolean = true,
    @Comment(
        "Download new versions automatically, check the file and install it on the next server restart.",
        "The previous jar is kept in plugins/LandClaim/update-backups.",
    )
    val autoDownload: Boolean = false,
)
