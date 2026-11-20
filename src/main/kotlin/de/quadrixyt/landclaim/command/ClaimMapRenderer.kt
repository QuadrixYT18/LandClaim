package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.model.LandRole
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player

/** Text map of the chunks around a player. Uses only the in-memory index; no chunk is loaded. */
class ClaimMapRenderer(private val lands: LandService, private val messages: Messages) {
    fun render(player: Player, halfWidth: Int = 12, halfHeight: Int = 5): List<Component> {
        val world = player.world.uid
        val centerX = player.location.blockX shr 4
        val centerZ = player.location.blockZ shr 4
        val locale = messages.locale(player)
        val lines = ArrayList<Component>()
        lines += messages.render(locale, "map.header", "x" to centerX, "z" to centerZ)
        for (dz in -halfHeight..halfHeight) {
            val line = Component.text()
            for (dx in -halfWidth..halfWidth) {
                val x = centerX + dx
                val z = centerZ + dz
                val land = lands.landAt(world, x, z)
                val (symbol, color) = when {
                    dx == 0 && dz == 0 -> "◆" to NamedTextColor.YELLOW
                    land == null -> "▪" to NamedTextColor.DARK_GRAY
                    land.owner == player.uniqueId -> "■" to NamedTextColor.GREEN
                    land.role(player.uniqueId) != LandRole.VISITOR -> "■" to NamedTextColor.AQUA
                    else -> "■" to NamedTextColor.RED
                }
                val hover = if (land == null) {
                    messages.render(locale, "map.hover-free", "x" to x, "z" to z)
                } else {
                    messages.render(locale, "map.hover-land", "x" to x, "z" to z, "land" to land.name, "owner" to Messages.name(land.owner))
                }
                line.append(Component.text(symbol, color).hoverEvent(HoverEvent.showText(hover)))
            }
            lines += line.build()
        }
        lines += messages.render(locale, "map.legend")
        return lines
    }
}
