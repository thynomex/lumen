package com.lumen.audio.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueSummaryTest {
    @Test fun positiveDurationsUnderOneMinuteAreShown() {
        assertEquals("1 song • less than 1 min remaining", formatQueueSummary(1, 59_999L))
    }

    @Test fun durationsKeepMinuteAndHourLabels() {
        assertEquals("2 songs • 1 min remaining", formatQueueSummary(2, 60_000L))
        assertEquals("3 songs • 1 hr 10 min remaining", formatQueueSummary(3, 4_200_000L))
    }

    @Test fun zeroDurationOmitsRemainingTime() {
        assertEquals("0 songs", formatQueueSummary(0, 0L))
    }
}
