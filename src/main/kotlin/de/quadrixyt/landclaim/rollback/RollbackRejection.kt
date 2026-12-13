package de.quadrixyt.landclaim.rollback

class RollbackRejection(val key: String, val placeholders: Map<String, Any?> = emptyMap()) : RuntimeException(key, null, false, false)
