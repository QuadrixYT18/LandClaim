package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.land.ChunkKey
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.paper.SafeTeleport
import org.bukkit.Material
import org.bukkit.entity.Player
import java.util.UUID

class BanMenu(private val context: MenuContext, private val menus: LandMenus) {
    private val messages = context.messages
    private val items = context.items

    fun open(player: Player, landId: UUID, page: Int = 0) {
        val land = context.lands.land(landId) ?: return
        val locale = messages.locale(player)
        val sheet = context.sheet(
            locale,
            messages.render(locale, "gui.bans.title", "land" to land.name),
            6,
            Material.RED_STAINED_GLASS_PANE,
        )
        val banned = land.bans.sortedBy { Messages.name(it) }
        sheet.paged(banned, page, { open(player, landId, it) }) { uuid ->
            val icon = items.head(uuid)
                .name(messages.render(locale, "gui.bans.entry", "player" to Messages.name(uuid)))
                .lore(messages.lines(locale, "gui.bans.entry-lore"))
                .build()
            icon to { click: MenuClick ->
                context.run(click.player, context.actions.setBan(click.player, landId, uuid, banned = false)) {
                    open(click.player, landId, page)
                }
            }
        }
        if (banned.isEmpty()) sheet.set(22, items.icon(locale, Material.COBWEB, "gui.bans.empty", "gui.bans.empty-lore"))
        sheet.button(49, items.icon(locale, Material.IRON_BARS, "gui.bans.add", "gui.bans.add-lore")) { click ->
            context.ask(click.player, "gui.input.player") { name -> ban(click.player, landId, name) }
        }
        sheet.back(45) { menus.openMain(it.player, landId) }
        sheet.open(player)
    }

    private fun ban(player: Player, landId: UUID, name: String) {
        val target = context.server.getPlayerExact(name) ?: context.server.getOfflinePlayerIfCached(name)
            ?: return messages.send(player, "player.unknown", "player" to name)
        context.run(player, context.actions.setBan(player, landId, target.uniqueId, banned = true)) { land ->
            messages.send(player, "bans.banned", "player" to (target.name ?: name), "land" to land.name)
            val online = target.player ?: return@run
            context.scheduler.entity(online, {
                if (context.lands.landAt(ChunkKey.of(online.location))?.id == land.id) {
                    SafeTeleport.teleport(online, online.world.spawnLocation)
                    messages.send(online, "bans.you-were-banned", "land" to land.name)
                }
            })
        }
    }
}
