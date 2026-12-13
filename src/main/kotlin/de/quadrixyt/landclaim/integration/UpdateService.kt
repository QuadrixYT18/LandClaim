package de.quadrixyt.landclaim.integration

import de.quadrixyt.landclaim.config.LandClaimConfig
import de.quadrixyt.landclaim.config.UpdateSource
import de.quadrixyt.landclaim.message.Messages
import de.quadrixyt.qavlen.paper.PaperScheduler
import de.quadrixyt.qavlen.updater.UpdateChecker
import de.quadrixyt.qavlen.updater.UpdateOptions
import de.quadrixyt.qavlen.updater.UpdateResult
import de.quadrixyt.qavlen.updater.UpdateWorkflow
import de.quadrixyt.qavlen.updater.paper.PaperUpdates
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.time.Duration
import java.util.logging.Level

// checks for new releases; with update-checker.auto-download it also stages them for the next restart
class UpdateService(
    private val plugin: JavaPlugin,
    private val scheduler: PaperScheduler,
    private val messages: Messages,
    private val config: () -> LandClaimConfig,
) : AutoCloseable {
    private val version = plugin.pluginMeta.version
    private var checker: UpdateChecker? = null
    private var workflow: UpdateWorkflow? = null
    private var task: ScheduledTask? = null

    @Volatile
    private var latest: UpdateResult? = null

    fun start() {
        close()
        val settings = config().updateChecker
        if (!settings.enabled) return
        val checker = createChecker()
        this.checker = checker
        if (settings.autoDownload) {
            try {
                val updates = PaperUpdates.workflow(plugin, checker) {
                    autoDownload(true)
                    installOnRestart(true)
                    checkInterval(settings.interval)
                    backupDirectory(plugin.dataPath.resolve("update-backups"), 3)
                }
                workflow = updates
                updates.start()
                return
            } catch (exception: Exception) {
                plugin.logger.log(Level.WARNING, "Automatic updates are not available; only checking for updates", exception)
            }
        }
        task = scheduler.asyncTimer(Duration.ofSeconds(20), settings.interval) { run(null) }
    }

    fun check(sender: CommandSender) {
        val checker = checker ?: return messages.send(sender, "update.disabled")
        checker.invalidate()
        run(sender)
    }

    private fun run(sender: CommandSender?) {
        val updates = workflow
        val check = updates?.check() ?: checker?.checkAsync() ?: return
        check.whenComplete { result, error ->
            if (error != null) {
                sender?.let { messages.send(it, "update.failed", "reason" to error.message) }
                return@whenComplete
            }
            val previous = latest
            latest = result
            when (result) {
                is UpdateResult.Available -> {
                    if (previous !is UpdateResult.Available || previous.latestVersion != result.latestVersion) {
                        plugin.logger.info("LandClaim ${result.latestVersion} is available (installed $version): ${result.releaseUrl}")
                    }
                    sender?.let { notify(it, result) }
                }
                is UpdateResult.UpToDate -> sender?.let { messages.send(it, "update.up-to-date", "version" to version) }
                is UpdateResult.Failed -> sender?.let { messages.send(it, "update.failed", "reason" to result.reason) }
            }
        }
    }

    fun onJoin(player: Player) {
        if (!config().updateChecker.notifyAdmins || !player.hasPermission("landclaim.admin.update")) return
        val staged = workflow?.pendingUpdate()
        if (staged != null) return messages.send(player, "update.staged", "version" to staged.version)
        val available = (workflow?.latestResult ?: latest) as? UpdateResult.Available ?: return
        notify(player, available)
    }

    private fun notify(sender: CommandSender, result: UpdateResult.Available) {
        val url = result.releaseUrl.toString()
        val link = Component.text(url, NamedTextColor.AQUA)
            .decorate(TextDecoration.UNDERLINED)
            .clickEvent(ClickEvent.openUrl(url))
        messages.send(sender, "update.available", "version" to result.latestVersion, "current" to version, "url" to link)
    }

    private fun createChecker(): UpdateChecker {
        val settings = config().updateChecker
        val options = UpdateOptions.builder().channel(settings.channel)
        return when (settings.source) {
            UpdateSource.GITHUB -> UpdateChecker.github(
                settings.project,
                version,
                options.assetPattern("""LandClaim-[0-9.]+\.jar""").build(),
            )
            UpdateSource.MODRINTH -> UpdateChecker.modrinth(
                settings.project,
                version,
                options.platform("paper").minecraftVersion(plugin.server.minecraftVersion).build(),
            )
            UpdateSource.HANGAR -> UpdateChecker.hangar(settings.project, version, options.build())
        }
    }

    override fun close() {
        task?.cancel()
        task = null
        // the workflow closes its checker as well
        workflow?.close() ?: checker?.close()
        workflow = null
        checker = null
    }
}
