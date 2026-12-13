package de.quadrixyt.landclaim.menu

import de.quadrixyt.qavlen.menu.menu
import de.quadrixyt.qavlen.menu.paper.PaperMenus
import de.quadrixyt.qavlen.paper.ItemBuilder
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Locale

class MenuSheet(
    private val menus: PaperMenus,
    private val items: MenuItems,
    val locale: Locale,
    private val title: Component,
    private val rows: Int,
    private val accent: Material,
) {
    private val slots = LinkedHashMap<Int, Pair<ItemStack, ((MenuClick) -> Unit)?>>()

    fun set(slot: Int, item: ItemStack, handler: ((MenuClick) -> Unit)? = null) {
        slots[slot] = item to handler
    }

    fun button(slot: Int, item: ItemStack, sound: Sound = Sound.UI_BUTTON_CLICK, handler: (MenuClick) -> Unit) {
        set(slot, item) { click ->
            click.player.playSound(click.player.location, sound, 0.6f, 1.0f)
            handler(click)
        }
    }

    fun back(slot: Int, handler: (MenuClick) -> Unit) {
        button(slot, items.icon(locale, Material.ARROW, "gui.back", null), Sound.ITEM_BOOK_PAGE_TURN, handler)
    }

    // icon row with its switch right below; up to seven per row pair, centred, with gaps when there are few
    fun toggles(toggles: List<Toggle>, firstRow: Int) {
        toggles.chunked(7).forEachIndexed { pair, group ->
            val row = firstRow + pair * 2
            val step = if (group.size <= 4) 2 else 1
            val firstColumn = 4 - (group.size - 1) * step / 2
            group.forEachIndexed { index, toggle ->
                val slot = row * 9 + firstColumn + index * step
                val sound = if (toggle.state == ToggleState.LOCKED) Sound.BLOCK_NOTE_BLOCK_BASS else Sound.BLOCK_LEVER_CLICK
                button(slot, toggle.icon, sound) { toggle.action(it) }
                button(slot + 9, items.switch(locale, toggle.state), sound) { toggle.action(it) }
            }
        }
    }

    fun <T> paged(entries: List<T>, page: Int, open: (Int) -> Unit, render: (T) -> Pair<ItemStack, (MenuClick) -> Unit>) {
        val content = (1 until rows - 1).flatMap { row -> (1..7).map { row * 9 + it } }
        val pages = maxOf(1, (entries.size + content.size - 1) / content.size)
        val current = page.coerceIn(0, pages - 1)
        entries.drop(current * content.size).take(content.size).forEachIndexed { index, entry ->
            val (item, action) = render(entry)
            button(content[index], item) { action(it) }
        }
        val bottom = (rows - 1) * 9
        if (current > 0) {
            val previous = items.icon(locale, Material.ARROW, "gui.previous", null, "page" to current, "pages" to pages)
            button(bottom + 3, previous, Sound.ITEM_BOOK_PAGE_TURN) { open(current - 1) }
        }
        if (current < pages - 1) {
            val next = items.icon(locale, Material.ARROW, "gui.next", null, "page" to current + 2, "pages" to pages)
            button(bottom + 5, next, Sound.ITEM_BOOK_PAGE_TURN) { open(current + 1) }
        }
    }

    fun open(player: Player) {
        val frame = ItemBuilder.of(Material.BLACK_STAINED_GLASS_PANE).hideTooltip().build()
        val corner = ItemBuilder.of(accent).hideTooltip().build()
        val last = rows * 9 - 1
        val spec = menu<Player, ItemStack>("landclaim", title, rows) {
            for (slot in 0..last) {
                val entry = slots[slot]
                val edgeRow = slot < 9 || slot > last - 9
                val edgeColumn = slot % 9 == 0 || slot % 9 == 8
                when {
                    entry != null -> item(slot, entry.first) { click -> entry.second?.invoke(click) }
                    edgeRow && edgeColumn -> item(slot, corner)
                    edgeRow || edgeColumn -> item(slot, frame)
                }
            }
        }
        menus.open(player, spec)
    }
}
