package de.quadrixyt.landclaim.menu

import org.bukkit.inventory.ItemStack

class Toggle(val icon: ItemStack, val state: ToggleState, val action: (MenuClick) -> Unit)
