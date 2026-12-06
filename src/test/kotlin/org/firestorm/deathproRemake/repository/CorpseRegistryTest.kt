package org.firestorm.deathproRemake.repository

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChunkIndexTest {

    @Test
    fun `chunkOf floors negative coordinates`() {
        assertEquals(0, ChunkIndex.chunkOf(0.0))
        assertEquals(0, ChunkIndex.chunkOf(15.9))
        assertEquals(1, ChunkIndex.chunkOf(16.0))
        assertEquals(-1, ChunkIndex.chunkOf(-0.5))
        assertEquals(-1, ChunkIndex.chunkOf(-16.0))
        assertEquals(-2, ChunkIndex.chunkOf(-16.1))
    }

    @Test
    fun `inChunk returns only entries in the same world and chunk`() {
        val index = ChunkIndex<String>()
        index.put(1, "world", 5.0, 5.0, "a")
        index.put(2, "world", 20.0, 5.0, "b")
        index.put(3, "world_nether", 5.0, 5.0, "c")

        assertEquals(listOf("a"), index.inChunk("world", 0, 0))
        assertEquals(listOf("b"), index.inChunk("world", 1, 0))
        assertEquals(listOf("c"), index.inChunk("world_nether", 0, 0))
        assertEquals(emptyList(), index.inChunk("world_the_end", 0, 0))
    }

    @Test
    fun `remove drops the entry from lookups`() {
        val index = ChunkIndex<String>()
        index.put(1, "world", 5.0, 5.0, "a")

        assertEquals("a", index.remove(1))
        assertNull(index.remove(1))
        assertEquals(emptyList(), index.inChunk("world", 0, 0))
        assertFalse(index.contains(1))
    }
}

class SentTeamsTest {

    private val alice = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val bob = UUID.fromString("00000000-0000-0000-0000-000000000002")

    @Test
    fun `markSent is true only the first time per viewer`() {
        val teams = SentTeams()

        assertTrue(teams.markSent(alice, 7))
        assertFalse(teams.markSent(alice, 7))
        assertTrue(teams.markSent(bob, 7))
    }

    @Test
    fun `removeCorpse returns the viewers that had the team`() {
        val teams = SentTeams()
        teams.markSent(alice, 7)
        teams.markSent(bob, 8)

        assertEquals(setOf(alice), teams.removeCorpse(7))
        assertTrue(teams.markSent(alice, 7))
    }

    @Test
    fun `clearViewer forgets everything sent to that viewer`() {
        val teams = SentTeams()
        teams.markSent(alice, 7)

        teams.clearViewer(alice)

        assertTrue(teams.markSent(alice, 7))
    }
}
