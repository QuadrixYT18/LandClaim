package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment
import de.quadrixyt.qavlen.serialization.NotBlank
import de.quadrixyt.qavlen.serialization.Pattern
import de.quadrixyt.qavlen.serialization.Range
import java.time.Duration

data class BlueMapSettings(
    val enabled: Boolean = true,
    @Comment("Name of the layer in the BlueMap menu.")
    @NotBlank
    val label: String = "Lands",
    val hiddenByDefault: Boolean = false,
    @Comment("Height the areas are drawn at.")
    @Range(min = -64.0, max = 320.0)
    val height: Int = 64,
    @Comment("Give every owner its own colour; otherwise 'color' is used for all lands.")
    val colorByOwner: Boolean = true,
    @Pattern("#[0-9a-fA-F]{6}")
    val color: String = "#3fb950",
    @Range(min = 0.0, max = 1.0)
    val fillOpacity: Double = 0.25,
    val showMembers: Boolean = true,
    val updateInterval: Duration = Duration.ofSeconds(5),
)
