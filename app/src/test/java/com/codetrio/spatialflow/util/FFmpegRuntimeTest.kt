package com.codetrio.spatialflow.util

import java.io.IOException
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class FFmpegRuntimeTest {
    @Test
    fun initialLoadFailureAndSubsequentAttemptsReachExceptionHandlers() {
        val first = Error("FFmpegKit failed to start", UnsatisfiedLinkError("Bad JNI version"))
        val retry = NoClassDefFoundError("Could not initialize FFmpegKitConfig")
        for (failure in listOf(first, retry)) {
            val caught = assertThrows(IOException::class.java) {
                withFFmpegKit<Unit> { throw failure }
            }
            assertSame(failure, caught.cause)
        }
    }

    @Test
    fun unrelatedErrorsPropagateUnchanged() {
        val failure = AssertionError("unexpected failure")
        val caught = assertThrows(AssertionError::class.java) {
            withFFmpegKit<Unit> { throw failure }
        }
        assertSame(failure, caught)
    }
}
