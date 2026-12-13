package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.NotBlank
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

data class ClaimSettings(
    @Comment("How members are carried over when lands merge. PRIMARY_ONLY or UNION.")
    val mergeMemberPolicy: MergeMemberPolicy = MergeMemberPolicy.PRIMARY_ONLY,
    @Comment("Time to confirm merges with differing settings, splits, transfers and deletions.")
    val confirmationTimeout: Duration = Duration.ofSeconds(30),
    @Range(min = 3.0, max = 64.0)
    val maxNameLength: Int = 32,
    @Comment("Name of new lands. {player} and {number} are replaced.")
    @NotBlank
    val defaultName: String = "{player}-{number}",
    @Comment("Mechanics (pistons, liquids, hoppers, ...) may cross between different lands of the same owner.")
    val trustSameOwner: Boolean = true,
) {
    val nameLimit: Int get() = maxNameLength
}
