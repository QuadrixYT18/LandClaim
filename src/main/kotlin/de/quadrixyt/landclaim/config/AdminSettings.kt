package de.quadrixyt.landclaim.config

import de.quadrixyt.qavlen.serialization.Comment

data class AdminSettings(
    @Comment("Permission to bypass land protection.")
    val bypassPermission: String = "landclaim.admin.bypass",
    @Comment("Admins must enable bypass with /claim admin bypass. Otherwise the permission alone bypasses.")
    val bypassRequiresToggle: Boolean = true,
    @Comment("Permission to ignore land and chunk limits.")
    val limitBypassPermission: String = "landclaim.admin.limits",
    @Comment("Permission to manage members, flags and settings of every land.")
    val managePermission: String = "landclaim.admin.manage",
    @Comment("Permission to roll back and inspect anywhere.")
    val rollbackPermission: String = "landclaim.admin.rollback",
    @Comment("Permission to join while claims could not be loaded (lockdown).")
    val lockdownBypassPermission: String = "landclaim.admin.lockdown",
    @Comment(
        "If claims cannot be loaded on startup: keep the server in lockdown (no joins, no world changes) instead of running unprotected.",
    )
    val lockdownOnLoadFailure: Boolean = true,
)
