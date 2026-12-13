package de.quadrixyt.landclaim.claim

class LandRejection(val key: String, val placeholders: Map<String, Any?> = emptyMap()) : RuntimeException(key, null, false, false)
