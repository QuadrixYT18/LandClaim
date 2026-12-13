package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.Pattern
import java.time.Duration

data class SyncSettings(
    @Comment("Poll land changes made by other servers. Not needed for a single server.")
    val enabled: Boolean = false,
    @Comment("Unique name of this server. Rollback jobs only resume on the server that created them.")
    @Pattern("[A-Za-z0-9_-]{1,64}")
    val serverId: String = "default",
    val interval: Duration = Duration.ofSeconds(2),
    @Comment("How long change notices are kept for servers that were offline.")
    val retention: Duration = Duration.ofDays(1),
)
