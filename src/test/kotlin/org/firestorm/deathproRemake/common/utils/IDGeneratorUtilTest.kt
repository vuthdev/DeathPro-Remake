package org.firestorm.deathproRemake.common.utils

import kotlin.test.Test
import kotlin.test.assertEquals

class IDGeneratorUtilTest {

    @Test
    fun `with no saved corpses ids start at the default`() {
        IDGeneratorUtil.seedBelow(null)

        assertEquals(-1000, IDGeneratorUtil.generateId())
        assertEquals(-1001, IDGeneratorUtil.generateId())
    }

    @Test
    fun `next id is below the lowest saved corpse id`() {
        IDGeneratorUtil.seedBelow(-1005)

        assertEquals(-1006, IDGeneratorUtil.generateId())
    }

    @Test
    fun `saved ids above the default never move the start up`() {
        IDGeneratorUtil.seedBelow(-10)

        assertEquals(-1000, IDGeneratorUtil.generateId())
    }
}
