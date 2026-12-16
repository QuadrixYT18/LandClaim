package de.quadrixyt.landclaim.menu

import de.quadrixyt.landclaim.claim.BulkClaims
import de.quadrixyt.landclaim.claim.ClaimService
import de.quadrixyt.landclaim.claim.LandActions
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.claim.limit.ClaimLimitService
import de.quadrixyt.landclaim.command.Confirmations
import de.quadrixyt.landclaim.command.Replies
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.land.LandPermissionService
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.landclaim.teleport.Teleports
import de.quadrixyt.landclaim.visual.ClaimVisualizer
import de.quadrixyt.qavlen.menu.paper.PaperMenus
import de.quadrixyt.qavlen.paper.PaperScheduler
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.Locale
import java.util.concurrent.CompletableFuture

class MenuContext(
    val server: Server,
    val lands: LandService,
    val actions: LandActions,
    val permissions: LandPermissionService,
    val messages: Messages,
    val replies: Replies,
    val scheduler: PaperScheduler,
    val menus: PaperMenus,
    val teleports: Teleports,
    val visualizer: ClaimVisualizer,
    val claims: ClaimService,
    val limits: ClaimLimitService,
    val bulk: BulkClaims,
    val confirmations: Confirmations,
    val config: () -> LandClaimConfig,
) {
    val items = MenuItems(server, messages)

    fun sheet(locale: Locale, title: Component, rows: Int, accent: Material): MenuSheet =
        MenuSheet(menus, items, locale, title, rows, accent)

    // runs a change; on success [then] runs on the player's thread, failures are reported with a sound
    fun <T> run(player: Player, future: CompletableFuture<T>, then: (T) -> Unit) {
        future.whenComplete { value, error ->
            scheduler.entity(player, {
                if (!player.isOnline) return@entity
                if (error != null) {
                    player.playSound(player.location, Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f)
                    replies.failure(player, error)
                } else {
                    then(value)
                }
            })
        }
    }

    // closing via the runtime ends the session; a plain closeInventory() in a click handler gets re-rendered
    fun close(player: Player) {
        menus.runtime.close(player, closeInventory = true)
    }

    fun ask(player: Player, promptKey: String, complete: (String) -> Unit) {
        close(player)
        // closing the menu cancels pending chat input, so ask only once it is really closed
        scheduler.entityLater(player, 2, {
            menus.requestText(player, messages.render(player, promptKey), { text ->
                val value = text.trim()
                if (value.isEmpty() || value.equals("cancel", true) || value.equals("abbrechen", true)) {
                    messages.send(player, "gui.input.cancelled")
                } else {
                    complete(value)
                }
            })
        })
    }
}
