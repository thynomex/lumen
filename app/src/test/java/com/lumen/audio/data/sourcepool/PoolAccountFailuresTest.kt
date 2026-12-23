package com.lumen.audio.data.sourcepool

import com.lumen.audio.data.innertube.InnerTubeHttpException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class PoolAccountFailuresTest {
    @Test fun httpAuthenticationFailuresAreRecognizedThroughCauses() {
        assertEquals("http_401", poolAuthFailureReason(InnerTubeHttpException(401)))
        assertEquals("http_403", poolAuthFailureReason(IOException("Provider failed", InnerTubeHttpException(403))))
        assertNull(poolAuthFailureReason(InnerTubeHttpException(404)))
        assertNull(poolAuthFailureReason(InnerTubeHttpException(503)))
    }

    @Test fun providerMessagesBecomeShortReasonsWithoutCredentialValues() {
        assertEquals("expired", poolAuthFailureReason("Bearer secret-account-value expired"))
        assertEquals("token_rejected", poolAuthFailureReason("Token secret-account-value rejected"))
        assertEquals("invalid", poolAuthFailureReason("Invalid user authentication"))
        assertEquals("unauthorized", poolAuthFailureReason("UNAUTHORIZED"))
        assertEquals("arl_rejected", poolAuthFailureReason("ARL secret-account-value rejected by gateway"))
        assertEquals("http_401", poolAuthFailureReason("HTTP 401"))
        assertEquals("unauthorized", poolAuthFailureReason("{\"USER_AUTH_REQUIRED\":\"User authentication required\"}"))
        assertEquals("token_rejected", poolAuthFailureReason("{\"VALID_TOKEN_REQUIRED\":\"Login required\"}"))
    }

    @Test fun ordinaryTrackAndNetworkFailuresDoNotReportTheAccount() {
        for (message in listOf("No matching track", "HTTP 404", "Connection timed out", "Connection reset", "HTTP 503")) {
            assertNull(message, poolAuthFailureReason(message))
        }
    }
}
