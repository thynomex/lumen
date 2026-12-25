package com.lumen.audio.service.quality

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class QualityUpgradeManagerTest {
    private val manager = QualityUpgradeManager
    private val ui = QualityUpgradeUiState
    private val candidate = QualityUpgradeManager.UpgradeCandidate("a", "url", "FLAC", "test", null, null)

    @After fun reset() = manager.forgetLastSession()

    private fun request() = QualityUpgradeManager.Pending("a", "same", "artist", 150, "AAC", null)
    private fun manual() = manager.enqueue(request(), manual = true)
    private fun auto() = manager.enqueue(request(), manual = false)

    @Test fun cancelledLookupCannotFinishAnIdenticalReplacement() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        manual()
        val old = async {
            manager.lookAgain("a", true) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                throw CancellationException("obsolete")
            }
        }
        started.await()
        old.cancel()
        manager.forgetLastSession()
        manual()
        val ready = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val fresh = async {
            manager.lookAgain("a", false) {
                ready.complete(Unit)
                finish.await()
                candidate
            }
        }
        ready.await()
        val message = ui.currentStatusMessage.value
        release.complete(Unit)
        old.join()
        assertTrue("pending manual request was lost: " + ui.currentStatusMessage.value, manager.isUpgrading("a"))
        assertEquals(message, ui.currentStatusMessage.value)
        assertTrue(ui.isUpgrading.value)
        finish.complete(Unit)
        assertEquals(candidate, fresh.await())
        assertFalse(manager.isUpgrading("a"))
        assertFalse(auto())
    }

    @Test fun cancelledOwnerCannotClearManualOrMarkAsked() = runTest {
        manual()
        try {
            manager.lookAgain("a", true) {
                manager.forgetLastSession()
                manual()
                throw CancellationException("old")
            }
            fail("cancelled lookup returned normally")
        } catch (e: CancellationException) {
            assertEquals("old", e.message)
        }
        assertTrue(manager.isUpgrading("a"))
        try {
            manager.lookAgain("a", false) { throw CancellationException("replacement") }
            fail("manual request was cleared")
        } catch (e: CancellationException) {
            assertEquals("replacement", e.message)
        }
        assertTrue(auto())
    }

    @Test fun lateSuccessCannotConsumeManualOverrideOrMarkReplacementAsked() = runTest {
        manual()
        assertNull(manager.lookAgain("a", true) {
            manual()
            candidate
        })
        try {
            manager.lookAgain("a", false) { throw CancellationException("cancel current") }
            fail("cancellation was swallowed or the manual override was lost")
        } catch (cancelled: CancellationException) {
            assertEquals("cancel current", cancelled.message)
        }
        assertFalse(manager.isUpgrading("a"))
        assertTrue(auto())
    }

    @Test fun staleExceptionCannotReportFailureOrSuppressRetry() = runTest {
        auto()
        assertNull(manager.lookAgain("a", true) {
            manager.forgetLastSession()
            assertTrue(auto())
            error("old error")
        })
        assertEquals("", ui.currentStatusMessage.value)
        assertTrue(manager.isUpgrading("a"))
        manager.forget("a")
        assertTrue(auto())
    }

    @Test fun disabledNoMatchFailureRetryAndRollbackRefusal() = runTest {
        assertTrue(auto())
        assertNull(manager.lookAgain("a", false) { error("must not run") })
        assertTrue(ui.currentStatusMessage.value.contains("disabled"))
        assertTrue(auto())
        assertNull(manager.lookAgain("a", true) { null })
        assertTrue(ui.currentStatusMessage.value.startsWith("No lossless"))
        assertFalse(auto())
        manual()
        assertNull(manager.lookAgain("a", false) { error("offline") })
        assertEquals("offline", ui.currentStatusMessage.value)
        assertFalse(auto())
        manual()
        assertEquals(candidate, manager.lookAgain("a", false) { candidate })
        manager.refuseUpgrades("a")
        assertFalse(auto())
        manual()
        assertEquals(candidate, manager.lookAgain("a", false) { candidate })
    }
}
