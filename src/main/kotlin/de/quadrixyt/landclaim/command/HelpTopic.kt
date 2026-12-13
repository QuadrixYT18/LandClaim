package de.quadrixyt.landclaim.command

enum class HelpTopic(val permission: String? = null) {
    CLAIMS,
    LANDS,
    MEMBERS,
    HISTORY,
    ADMIN("landclaim.admin"),
}
