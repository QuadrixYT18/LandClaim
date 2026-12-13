package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.land.Land

sealed interface ClaimOutcome {
    data class Done(val key: String, val placeholders: Map<String, Any?>, val land: Land?, val report: MergeReport? = null) : ClaimOutcome

    data class Confirm(val key: String, val placeholders: Map<String, Any?>, val report: MergeReport? = null) : ClaimOutcome
}
