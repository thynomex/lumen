package com.codetrio.spatialflow.data.sourcepool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LosslessProviderTest {
    private val defaults = listOf("monochrome", "qobuz", "tidal", "deezer", "saavn")

    @Test
    fun disabledProvidersStayDisabledIncludingOnTheFirstRunAfterUpgrade() {
        val order = LosslessProvider.priorityOrder("deezer,tidal", setOf("monochrome", "deezer"))
        assertEquals(listOf("tidal", "qobuz", "saavn"), order.map { it.id })
        assertTrue(LosslessProvider.priorityOrder(null, defaults.toSet()).isEmpty())
    }
}
