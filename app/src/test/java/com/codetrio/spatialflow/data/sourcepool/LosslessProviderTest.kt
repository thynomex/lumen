package com.codetrio.spatialflow.data.sourcepool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LosslessProviderTest {
    private val defaults = listOf("monochrome", "qobuz", "tidal", "deezer", "saavn")

    @Test
    fun missingOrObsoleteSettingsRestoreTheAvailableProviders() {
        for (saved in listOf(null, "", " ", "retired,unknown")) {
            assertEquals(defaults, LosslessProvider.priorityOrder(saved).map { it.id })
        }
    }

    @Test
    fun unknownIdsDoNotReorderKnownProvidersAndAliasesAreDeduplicated() {
        val order = LosslessProvider.priorityOrder("retired, tidal ,JioSaavn,saavn,MONO,tidal,,")
        assertEquals(listOf("tidal", "saavn", "monochrome", "qobuz", "deezer"), order.map { it.id })
    }

    @Test
    fun disabledProvidersStayDisabledIncludingOnTheFirstRunAfterUpgrade() {
        val order = LosslessProvider.priorityOrder("deezer,tidal", setOf("monochrome", "deezer"))
        assertEquals(listOf("tidal", "qobuz", "saavn"), order.map { it.id })
        assertTrue(LosslessProvider.priorityOrder(null, defaults.toSet()).isEmpty())
    }
}
