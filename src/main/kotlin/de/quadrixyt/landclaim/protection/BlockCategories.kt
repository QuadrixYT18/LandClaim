package de.quadrixyt.landclaim.protection

import de.quadrixyt.landclaim.model.LandPermission
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.Container
import org.bukkit.entity.Enemy
import org.bukkit.entity.Entity
import org.bukkit.entity.ExperienceOrb
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.TNTPrimed
import java.util.EnumSet

/** Maps blocks and items to the land permission an interaction needs. */
object BlockCategories {
    private val CONTAINERS: Set<Material> = materials {
        it in setOf(
            Material.BARREL, Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER, Material.HOPPER, Material.DROPPER,
            Material.DISPENSER, Material.BREWING_STAND, Material.LECTERN, Material.CHISELED_BOOKSHELF, Material.DECORATED_POT,
            Material.JUKEBOX, Material.CRAFTER, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.COMPOSTER, Material.BEEHIVE,
            Material.BEE_NEST, Material.CAULDRON, Material.WATER_CAULDRON, Material.LAVA_CAULDRON, Material.POWDER_SNOW_CAULDRON,
        ) || Tag.SHULKER_BOXES.isTagged(it) || (it.name.endsWith("CHEST") && it != Material.ENDER_CHEST) || it.name.endsWith("_SHELF")
    }

    private val DOORS: Set<Material> = materials { Tag.DOORS.isTagged(it) || Tag.TRAPDOORS.isTagged(it) || Tag.FENCE_GATES.isTagged(it) }

    private val REDSTONE: Set<Material> = materials {
        Tag.BUTTONS.isTagged(it) || Tag.PRESSURE_PLATES.isTagged(it) || it in setOf(
            Material.LEVER, Material.REPEATER, Material.COMPARATOR, Material.DAYLIGHT_DETECTOR, Material.NOTE_BLOCK,
            Material.REDSTONE_WIRE, Material.TRIPWIRE, Material.TARGET,
        ) || it.name.endsWith("COPPER_BULB")
    }

    private val INTERACT: Set<Material> = materials {
        Tag.BEDS.isTagged(it) || Tag.CANDLES.isTagged(it) || Tag.CANDLE_CAKES.isTagged(it) || Tag.FLOWER_POTS.isTagged(it) ||
            Tag.ALL_SIGNS.isTagged(it) || Tag.ANVIL.isTagged(it) || it in setOf(
                Material.RESPAWN_ANCHOR, Material.CAKE, Material.BELL, Material.BEACON, Material.LODESTONE, Material.DRAGON_EGG,
                Material.END_PORTAL_FRAME, Material.SPAWNER, Material.TRIAL_SPAWNER, Material.COMMAND_BLOCK, Material.STRUCTURE_BLOCK,
            )
    }

    /** Blocks that are harvested by right-clicking and therefore count as breaking. */
    private val HARVEST: Set<Material> = materials {
        it in setOf(Material.SWEET_BERRY_BUSH, Material.CAVE_VINES, Material.CAVE_VINES_PLANT, Material.PUMPKIN) || it.name.startsWith("POTTED_")
    }

    /** Items whose use on a block changes the world. */
    private val MODIFYING_ITEMS: Set<Material> = materials {
        Tag.ITEMS_HOES.isTagged(it) || Tag.ITEMS_AXES.isTagged(it) || Tag.ITEMS_SHOVELS.isTagged(it) || it in setOf(
            Material.FLINT_AND_STEEL, Material.FIRE_CHARGE, Material.HONEYCOMB, Material.BONE_MEAL, Material.ARMOR_STAND,
            Material.ITEM_FRAME, Material.GLOW_ITEM_FRAME, Material.PAINTING, Material.END_CRYSTAL, Material.LEAD, Material.BRUSH,
            Material.SHEARS, Material.GLASS_BOTTLE, Material.POTION, Material.INK_SAC, Material.GLOW_INK_SAC, Material.WIND_CHARGE,
        ) || it.name.endsWith("_SPAWN_EGG") || it.name.endsWith("MINECART") || it.name.endsWith("_BOAT") || it.name.endsWith("_RAFT") ||
            it.name.endsWith("_DYE") || it.name.endsWith("BUCKET") || it.name.endsWith("_HARNESS")
    }

    /** The permission needed to right-click [block], or null when the interaction is harmless. */
    fun interaction(block: Block): LandPermission? {
        val type = block.type
        return when {
            type in CONTAINERS -> LandPermission.CONTAINER
            type in DOORS -> LandPermission.DOORS
            type in REDSTONE -> LandPermission.REDSTONE
            type in HARVEST -> LandPermission.BREAK
            type in INTERACT -> LandPermission.INTERACT
            @Suppress("DEPRECATION") type.isInteractable && block.getState(false) is Container -> LandPermission.CONTAINER
            else -> null
        }
    }

    fun modifiesWithItem(item: Material): Boolean = item in MODIFYING_ITEMS

    fun isPressurePlate(type: Material): Boolean = Tag.PRESSURE_PLATES.isTagged(type) || type == Material.TRIPWIRE

    fun isTrampleTarget(type: Material): Boolean = type == Material.FARMLAND || type == Material.TURTLE_EGG || type == Material.SNIFFER_EGG

    fun isFire(type: Material): Boolean = type == Material.FIRE || type == Material.SOUL_FIRE

    /**
     * Entities a land protects from players without ENTITIES permission: everything that is not a player, an enemy
     * (monsters can be fought anywhere if configured) or a transient object.
     */
    fun isProtectedEntity(entity: Entity, allowMonsterDamage: Boolean): Boolean = when (entity) {
        is Player, is Item, is ExperienceOrb, is Projectile, is FallingBlock, is TNTPrimed -> false
        is Enemy -> !allowMonsterDamage
        else -> true
    }

    private inline fun materials(predicate: (Material) -> Boolean): Set<Material> =
        Material.entries.filterTo(EnumSet.noneOf(Material::class.java)) { !it.isLegacy && predicate(it) }
}
