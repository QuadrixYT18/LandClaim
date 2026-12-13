package de.quadrixyt.landclaim.integration.bluemap

import com.flowpowered.math.vector.Vector2d
import de.bluecolored.bluemap.api.BlueMapAPI
import de.bluecolored.bluemap.api.markers.MarkerSet
import de.bluecolored.bluemap.api.markers.ShapeMarker
import de.bluecolored.bluemap.api.math.Color
import de.bluecolored.bluemap.api.math.Shape
import de.quadrixyt.landclaim.claim.LandService
import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.land.Land
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.paper.PaperScheduler
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import java.util.UUID
import java.util.function.Consumer
import java.util.logging.Level
import java.util.logging.Logger

// only created when BlueMap is installed, so its classes are never loaded otherwise
class BlueMapLayer(
    private val lands: LandService,
    private val scheduler: PaperScheduler,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) : AutoCloseable {
    @Volatile
    private var api: BlueMapAPI? = null

    @Volatile
    private var drawn = -1L
    private var task: ScheduledTask? = null

    private val enable = Consumer<BlueMapAPI> {
        api = it
        drawn = -1
        scheduler.async { redraw() }
    }
    private val disable = Consumer<BlueMapAPI> { api = null }

    fun start() {
        BlueMapAPI.onEnable(enable)
        BlueMapAPI.onDisable(disable)
        val interval = config().blueMap.updateInterval
        task = scheduler.asyncTimer(interval, interval) {
            if (lands.revision != drawn) redraw()
        }
    }

    @Synchronized
    private fun redraw() {
        val api = api ?: return
        val revision = lands.revision
        try {
            val settings = config().blueMap
            val byWorld = lands.all().groupBy { it.world }
            // BlueMap world id -> markers of the lands in that world
            val markersByWorld = HashMap<String, Map<String, ShapeMarker>>()
            for ((worldId, worldLands) in byWorld) {
                val bukkitWorld = org.bukkit.Bukkit.getWorld(worldId) ?: continue
                val blueMapWorld = api.getWorld(bukkitWorld).orElse(null) ?: continue
                markersByWorld[blueMapWorld.id] = worldLands.mapNotNull { land -> marker(land)?.let { "land-${land.id}" to it } }.toMap()
            }
            for (map in api.maps) {
                val markers = markersByWorld[map.world.id].orEmpty()
                val set = map.markerSets.getOrPut(SET_ID) {
                    MarkerSet.builder().label(settings.label).toggleable(true).defaultHidden(settings.hiddenByDefault).build()
                }
                set.label = settings.label
                set.markers.keys.retainAll(markers.keys)
                set.markers.putAll(markers)
            }
            drawn = revision
        } catch (exception: RuntimeException) {
            logger.log(Level.WARNING, "Could not update BlueMap markers", exception)
        }
    }

    private fun marker(land: Land): ShapeMarker? {
        val outline = LandOutline.of(land.chunks) ?: return null
        val settings = config().blueMap
        val color = if (settings.colorByOwner) ownerColor(land.owner) else Color(settings.color.removePrefix("#").toInt(16))
        return ShapeMarker.builder()
            .label(land.name)
            .shape(shape(outline.outer), settings.height.toFloat())
            .holes(*outline.holes.map(::shape).toTypedArray())
            .centerPosition()
            .lineColor(Color(color.red, color.green, color.blue, 1f))
            .fillColor(Color(color.red, color.green, color.blue, settings.fillOpacity.toFloat()))
            .lineWidth(2)
            .depthTestEnabled(false)
            .detail(detail(land))
            .build()
    }

    private fun shape(points: List<Point>): Shape = Shape(points.map { Vector2d(it.x.toDouble(), it.z.toDouble()) })

    private fun detail(land: Land): String {
        val members = land.members.keys.joinToString(", ") { html(Messages.name(it)) }.ifEmpty { "-" }
        return buildString {
            append("<div style=\"font-weight:bold;font-size:1.1em\">").append(html(land.name)).append("</div>")
            append("<div>Owner: ").append(html(Messages.name(land.owner))).append("</div>")
            append("<div>Size: ").append(land.size).append(if (land.size == 1) " chunk" else " chunks").append("</div>")
            if (config().blueMap.showMembers) append("<div>Members: ").append(members).append("</div>")
        }
    }

    // land and player names come from players, so they must never reach the page as HTML
    private fun html(text: String): String = buildString(text.length) {
        for (char in text) {
            when (char) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(char)
            }
        }
    }

    private fun ownerColor(owner: UUID): Color {
        val hue = ((owner.hashCode().toLong() and 0xFFFFFFFFL) % 360).toFloat() / 360f
        val rgb = java.awt.Color.HSBtoRGB(hue, 0.65f, 0.95f)
        return Color(rgb and 0xFFFFFF)
    }

    override fun close() {
        task?.cancel()
        BlueMapAPI.unregisterListener(enable)
        BlueMapAPI.unregisterListener(disable)
        api?.let { api -> api.maps.forEach { it.markerSets.remove(SET_ID) } }
        api = null
    }

    private companion object {
        const val SET_ID = "landclaim"
    }
}
