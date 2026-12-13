package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.land.Land

data class SplitPlan(val keeper: Land, val created: List<Land>)
