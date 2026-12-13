package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

data class InactivitySettings(
    val enabled: Boolean = true,
    @Comment("Days without login after which a land is released.")
    @Range(min = 7.0, max = 3650.0)
    val days: Int = 30,
    @Comment("A land stays as long as its owner or any member was online within that time.")
    val countMembers: Boolean = true,
    @Comment("Owners with this permission never lose their lands (checked through LuckPerms for offline players).")
    val exemptPermission: String = "landclaim.inactivity.exempt",
    val checkInterval: Duration = Duration.ofHours(6),
)
