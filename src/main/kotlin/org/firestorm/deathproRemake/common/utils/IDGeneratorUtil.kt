package org.firestorm.deathproRemake.common.utils

import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

object IDGeneratorUtil {
    private const val START_ID = -1000
    private val currentId = AtomicInteger(START_ID)

    // Saved corpses keep their ids across restarts; a reused id would overwrite one
    // in the database and give two client entities the same id.
    fun seedBelow(lowestSavedId: Int?) {
        val next = if (lowestSavedId == null) START_ID else minOf(START_ID, lowestSavedId - 1)
        currentId.set(next)
    }

    fun generateId(): Int {
        return currentId.getAndDecrement()
    }
}