package de.quadrixyt.landclaim.land

enum class LandSetting(val default: Boolean) {
    ENTRY_NOTIFICATIONS(true),

    PUBLIC_MEMBER_LIST(false),

    INHERIT_MEMBERS_ON_SPLIT(true),

    DENY_VISITOR_ENTRY(false),

    PUBLIC_VISITS(false),
}
