package org.firestorm.deathproRemake.common.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CorpseNamesTest {

    @Test
    fun `name fits the 16 character profile limit for every id`() {
        listOf(Int.MIN_VALUE, Int.MAX_VALUE, -1000, 0).forEach { id ->
            val name = CorpseNames.forEntity(id)
            assertTrue(name.length <= 16, "'$name' is ${name.length} chars")
        }
    }

    @Test
    fun `name is unique per corpse and never a real player name`() {
        assertEquals("npc_-1000", CorpseNames.forEntity(-1000))
        assertNotEquals(CorpseNames.forEntity(-1000), CorpseNames.forEntity(-1001))
    }
}
