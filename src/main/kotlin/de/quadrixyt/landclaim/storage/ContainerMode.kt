package de.quadrixyt.landclaim.storage

enum class ContainerMode {
    TAKE_OUT,

    PUT_BACK,

    RESTORE_INTO,

    RETURN_TO_ACTOR,
    ;

    fun inverse(): ContainerMode = when (this) {
        TAKE_OUT -> RESTORE_INTO
        PUT_BACK -> RETURN_TO_ACTOR
        RESTORE_INTO -> TAKE_OUT
        RETURN_TO_ACTOR -> PUT_BACK
    }
}
