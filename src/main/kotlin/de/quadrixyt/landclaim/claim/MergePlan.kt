package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.land.Land

data class MergePlan(val result: Land, val secondaries: List<Land>, val report: MergeReport)
