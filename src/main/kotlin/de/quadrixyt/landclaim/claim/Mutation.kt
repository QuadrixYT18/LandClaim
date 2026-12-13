package de.quadrixyt.landclaim.claim

import de.quadrixyt.landclaim.land.LandChangeSet

class Mutation<T>(val changes: LandChangeSet, val value: T) {
    companion object {
        fun <T> none(value: T): Mutation<T> = Mutation(LandChangeSet(), value)
    }
}
