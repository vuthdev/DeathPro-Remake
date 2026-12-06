package org.firestorm.deathproRemake.repository

import org.firestorm.deathproRemake.storage.database.table.CorpseTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CorpseRepositoryLowestIdTest {

    private val url = "jdbc:sqlite:file:lowest_id_test?mode=memory&cache=shared"

    // Shared in-memory SQLite lives only while a connection stays open.
    private lateinit var keepAlive: Connection

    @BeforeTest
    fun setUp() {
        keepAlive = DriverManager.getConnection(url)
        Database.connect(url, driver = "org.sqlite.JDBC")
        transaction { SchemaUtils.create(CorpseTable) }
    }

    @AfterTest
    fun tearDown() {
        transaction { SchemaUtils.drop(CorpseTable) }
        keepAlive.close()
    }

    @Test
    fun `empty table has no lowest id`() {
        assertNull(CorpseRepository.lowestIdOnMain())
    }

    @Test
    fun `returns the most negative saved id`() {
        listOf(-1000, -1004, -1002).forEach(::insertCorpse)

        assertEquals(-1004, CorpseRepository.lowestIdOnMain())
    }

    private fun insertCorpse(id: Int) = transaction {
        CorpseTable.insert {
            it[corpseId] = id
            it[playerUuid] = UUID.randomUUID()
            it[playerName] = "TestPlayer"
            it[world] = "world"
            it[x] = 0.0
            it[y] = 64.0
            it[z] = 0.0
            it[skinTexture] = "fake-texture"
            it[remainingSeconds] = 10L
            it[spawnedAt] = 0L
        }
    }
}
