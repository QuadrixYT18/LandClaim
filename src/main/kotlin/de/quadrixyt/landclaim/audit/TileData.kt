package de.quadrixyt.landclaim.audit

import com.destroystokyo.paper.profile.ProfileProperty
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.Nameable
import org.bukkit.block.Banner
import org.bukkit.block.Beacon
import org.bukkit.block.Beehive
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.BrushableBlock
import org.bukkit.block.Campfire
import org.bukkit.block.CommandBlock
import org.bukkit.block.CreatureSpawner
import org.bukkit.block.DecoratedPot
import org.bukkit.block.Jukebox
import org.bukkit.block.Sign
import org.bukkit.block.Skull
import org.bukkit.block.TileState
import org.bukkit.block.banner.Pattern
import org.bukkit.block.sign.Side
import org.bukkit.entity.EntityType
import org.bukkit.inventory.BlockInventoryHolder
import java.util.UUID

/**
 * Captures and restores block-entity data that Paper exposes: custom names, sign texts, banner patterns, skull
 * profiles, spawner types, command blocks, decorated pot sherds and beacon effects.
 *
 * Inventories, records, campfire items, bees and brushable items are deliberately not captured: they drop or leave
 * when the block is destroyed, so restoring them would duplicate items. [losesContents] reports such blocks, which
 * are therefore only partially restorable.
 */
object TileData {
    private val components = GsonComponentSerializer.gson()

    fun capture(state: BlockState): String? {
        if (state !is TileState) return null
        val json = JsonObject()
        (state as? Nameable)?.customName()?.let { json.addProperty("name", components.serialize(it)) }
        when (state) {
            is Sign -> {
                json.addProperty("waxed", state.isWaxed)
                for (side in Side.entries) {
                    val data = JsonObject()
                    val signSide = state.getSide(side)
                    val lines = JsonArray()
                    signSide.lines().forEach { lines.add(components.serialize(it)) }
                    data.add("lines", lines)
                    data.addProperty("glowing", signSide.isGlowingText)
                    signSide.color?.let { data.addProperty("color", it.name) }
                    json.add(side.name, data)
                }
            }
            is Banner -> {
                val patterns = JsonArray()
                state.patterns.forEach { pattern ->
                    val entry = JsonObject()
                    entry.addProperty("color", pattern.color.name)
                    entry.addProperty("pattern", RegistryAccess.registryAccess().getRegistry(RegistryKey.BANNER_PATTERN).getKey(pattern.pattern)?.asString())
                    patterns.add(entry)
                }
                json.add("patterns", patterns)
            }
            is Skull -> state.playerProfile?.let { profile ->
                profile.id?.let { json.addProperty("profile-id", it.toString()) }
                profile.name?.let { json.addProperty("profile-name", it) }
                profile.properties.firstOrNull { it.name == "textures" }?.let {
                    json.addProperty("textures", it.value)
                    it.signature?.let { signature -> json.addProperty("signature", signature) }
                }
            }
            is CreatureSpawner -> state.spawnedType?.let { json.addProperty("spawned", it.name) }
            is CommandBlock -> json.addProperty("command", state.command)
            is DecoratedPot -> {
                val sherds = JsonObject()
                state.sherds.forEach { (side, material) -> sherds.addProperty(side.name, material.name) }
                json.add("sherds", sherds)
            }
            is Beacon -> {
                state.primaryEffect?.type?.key?.asString()?.let { json.addProperty("primary", it) }
                state.secondaryEffect?.type?.key?.asString()?.let { json.addProperty("secondary", it) }
            }
        }
        return if (json.size() == 0) null else json.toString()
    }

    /** Applies data captured by [capture] to the block entity at [block]. Unknown or mismatching parts are ignored. */
    fun apply(block: Block, data: String) {
        val json = JsonParser.parseString(data).asJsonObject
        val state = block.getState(false) as? TileState ?: return
        json.get("name")?.asString?.let { name -> (state as? Nameable)?.customName(components.deserialize(name)) }
        when (state) {
            is Sign -> {
                json.get("waxed")?.asBoolean?.let { state.isWaxed = it }
                for (side in Side.entries) {
                    val sideData = json.getAsJsonObject(side.name) ?: continue
                    val signSide = state.getSide(side)
                    sideData.getAsJsonArray("lines")?.forEachIndexed { index, line ->
                        if (index < 4) signSide.line(index, components.deserialize(line.asString))
                    }
                    sideData.get("glowing")?.asBoolean?.let { signSide.isGlowingText = it }
                    sideData.get("color")?.asString?.let { color -> runCatching { DyeColor.valueOf(color) }.getOrNull()?.let { signSide.color = it } }
                }
            }
            is Banner -> {
                val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.BANNER_PATTERN)
                state.patterns = json.getAsJsonArray("patterns")?.mapNotNull { element ->
                    val entry = element.asJsonObject
                    val type = entry.get("pattern")?.asString?.let { registry.get(Key.key(it)) } ?: return@mapNotNull null
                    val color = runCatching { DyeColor.valueOf(entry.get("color").asString) }.getOrNull() ?: return@mapNotNull null
                    Pattern(color, type)
                }.orEmpty()
            }
            is Skull -> {
                val id = json.get("profile-id")?.asString?.let(UUID::fromString)
                val name = json.get("profile-name")?.asString
                if (id != null || name != null) {
                    val profile = Bukkit.createProfile(id, name)
                    json.get("textures")?.asString?.let { profile.setProperty(ProfileProperty("textures", it, json.get("signature")?.asString)) }
                    state.setPlayerProfile(profile)
                }
            }
            is CreatureSpawner -> json.get("spawned")?.asString?.let { type -> runCatching { EntityType.valueOf(type) }.getOrNull()?.let { state.spawnedType = it } }
            is CommandBlock -> json.get("command")?.asString?.let { state.setCommand(it) }
            is DecoratedPot -> json.getAsJsonObject("sherds")?.entrySet()?.forEach { (side, material) ->
                val potSide = runCatching { DecoratedPot.Side.valueOf(side) }.getOrNull() ?: return@forEach
                Material.matchMaterial(material.asString)?.let { state.setSherd(potSide, it) }
            }
            is Beacon -> {
                val effects = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT)
                json.get("primary")?.asString?.let { key -> effects.get(Key.key(key))?.let { state.setPrimaryEffect(it) } }
                json.get("secondary")?.asString?.let { key -> effects.get(Key.key(key))?.let { state.setSecondaryEffect(it) } }
            }
        }
        state.update(true, false)
    }

    /** Whether destroying this block drops or releases contents that a rollback must not recreate. */
    fun losesContents(state: BlockState): Boolean = when (state) {
        is BlockInventoryHolder -> state.inventory.contents.any { it != null && !it.type.isAir }
        is Jukebox -> state.hasRecord()
        is Campfire -> (0 until state.size).any { state.getItem(it) != null }
        is Beehive -> state.entityCount > 0
        is BrushableBlock -> state.item != null && !state.item.type.isAir
        else -> false
    }

}
