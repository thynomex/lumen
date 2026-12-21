package com.lumen.audio.data.deezer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DeezerAccountContextsTest {
    private val contexts = DeezerAudioProvider.AccountContexts { mutableMapOf<String, String>() }

    @Test fun onlyTheConfiguredIdentitySharesResultsAcrossRequests() = runBlocking {
        contexts.use("lease") { _, cache -> cache.put("track", "lease stream") }
        assertFalse(contexts.hasConfiguredAccount)
        assertNull(contexts.use("lease") { _, cache -> cache["track"] })

        contexts.configure("personal", true)
        contexts.use(null) { _, cache -> cache.put("track", "personal stream") }
        assertEquals("personal stream", contexts.use(" personal ") { _, cache -> cache["track"] })
        assertNull(contexts.use("lease") { _, cache -> cache["track"] })
        assertEquals("personal", contexts.use(null) { account, _ -> account.arl })

        contexts.configure(null, false)
        assertNull(contexts.use<String>(null) { _, _ -> error("Disconnected account was selected") })
        assertNull(contexts.use("personal") { _, cache -> cache["track"] })
        assertFalse(contexts.hasConfiguredAccount)
    }

    @Test fun rotationDiscardsALateResultEvenWhenTheSameTokenIsReconnected() = runBlocking {
        contexts.configure("first", true)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val late = worker.submit<String?> {
                runBlocking {
                    contexts.use("first") { _, cache ->
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        cache["track"] = "old stream"
                        "old stream"
                    }
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            contexts.configure("second", true)
            contexts.use(null) { _, cache -> cache.put("track", "second stream") }
            contexts.configure(null, false)
            contexts.configure("first", true)
            release.countDown()
            assertNull(late.get(5, TimeUnit.SECONDS))
            assertNull(contexts.use(null) { _, cache -> cache["track"] })
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }
}
