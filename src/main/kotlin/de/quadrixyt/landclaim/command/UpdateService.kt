package de.quadrixyt.landclaim.command

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.config.UpdateSource
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.updater.UpdateChecker
import de.quadrixyt.qavlen.updater.UpdateResult
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.logging.Logger

/**
 * Periodic update check through Qavlen's [UpdateChecker]. Runs asynchronously, only reports and never downloads
 * or installs anything.
 */
class UpdateService(
    private val version: String,
    private val minecraftVersion: String,
    private val scheduler: PaperScheduler,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
    private val logger: Logger,
) : AutoCloseable {
    private var checker: UpdateChecker? = null
    private var task: ScheduledTask? = null

    @Volatile
    private var latest: UpdateResult? = null

    fun start() {
        close()
        val settings = config().updateChecker
        if (!settings.enabled) return
        val checker = when (settings.source) {
            UpdateSource.MODRINTH -> UpdateChecker.modrinth(settings.project, version) {
                channel(settings.channel)
                platform("paper")
                minecraftVersion(minecraftVersion)
            }
            UpdateSource.GITHUB -> UpdateChecker.github(settings.project, version) { channel(settings.channel) }
            UpdateSource.HANGAR -> UpdateChecker.hangar(settings.project, version) { channel(settings.channel) }
        }
        this.checker = checker
        task = scheduler.asyncTimer(java.time.Duration.ofSeconds(20), settings.interval) { run(checker, null) }
    }

    /** Checks now and reports the result to [sender]. */
    fun check(sender: CommandSender) {
        val checker = checker ?: return messages.send(sender, "update.disabled")
        checker.invalidate()
        run(checker, sender)
    }

    private fun run(checker: UpdateChecker, sender: CommandSender?) {
        checker.checkAsync().whenComplete { result, error ->
            if (error != null) {
                logger.fine("Update check failed: ${error.message}")
                sender?.let { messages.send(it, "update.failed", "reason" to error.message) }
                return@whenComplete
            }
            val previous = latest
            latest = result
            when (result) {
                is UpdateResult.Available -> {
                    if (previous !is UpdateResult.Available || previous.latestVersion != result.latestVersion) {
                        logger.info("A new LandClaim version is available: ${result.latestVersion} (installed $version): ${result.releaseUrl}")
                    }
                    sender?.let { notify(it, result) }
                }
                is UpdateResult.UpToDate -> sender?.let { messages.send(it, "update.up-to-date", "version" to version) }
                is UpdateResult.Failed -> {
                    logger.fine("Update check failed: ${result.reason}")
                    sender?.let { messages.send(it, "update.failed", "reason" to result.reason) }
                }
            }
        }
    }

    /** Tells an administrator about an available update when they join. */
    fun onJoin(player: Player) {
        val result = latest as? UpdateResult.Available ?: return
        if (config().updateChecker.notifyAdmins && player.hasPermission("landclaim.admin.update")) notify(player, result)
    }

    private fun notify(sender: CommandSender, result: UpdateResult.Available) {
        val link = Component.text(result.releaseUrl.toString(), NamedTextColor.AQUA)
            .decorate(TextDecoration.UNDERLINED)
            .clickEvent(ClickEvent.openUrl(result.releaseUrl.toString()))
        messages.send(sender, "update.available", "version" to result.latestVersion, "current" to version, "url" to link)
    }

    override fun close() {
        task?.cancel()
        task = null
        checker?.close()
        checker = null
    }
}
