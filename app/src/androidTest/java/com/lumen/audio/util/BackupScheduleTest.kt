package com.lumen.audio.util

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class BackupScheduleTest {
    @Test fun schedulingTwiceKeepsOnePeriodicWorkerAndOptOutCancelsIt() {
        val manager = WorkManager.getInstance(InstrumentationRegistry.getInstrumentation().targetContext)
        val name = "lumen-schedule-test-" + UUID.randomUUID()
        fun reconcile(enabled: Boolean, frequency: String) {
            AutoBackupWorker.reconcile(manager, name, enabled, frequency).result.get(15, TimeUnit.SECONDS)
        }
        fun active() = manager.getWorkInfosForUniqueWork(name).get(15, TimeUnit.SECONDS).filterNot { it.state.isFinished }
        try {
            reconcile(true, "weekly")
            val weekly = active().single()
            assertEquals(TimeUnit.DAYS.toMillis(7), weekly.periodicityInfo?.repeatIntervalMillis)
            reconcile(true, "WEEKLY")
            assertEquals(weekly.id, active().single().id)
            reconcile(true, "DAILY")
            assertEquals(TimeUnit.DAYS.toMillis(1), active().single().periodicityInfo?.repeatIntervalMillis)
            reconcile(true, "MANUAL")
            assertTrue(active().isEmpty())
            reconcile(true, "WEEKLY")
            reconcile(false, "WEEKLY")
            assertTrue(active().isEmpty())
        } finally { manager.cancelUniqueWork(name).result.get(15, TimeUnit.SECONDS) }
    }
}
