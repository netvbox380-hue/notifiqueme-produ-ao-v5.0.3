package work.notifique_me.nativeapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.WorkManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NativeFcmTokenSyncSchedulerTest {
    @Test fun schedulesUniqueConnectedTokenRebindWithExponentialBackoff() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workManager = WorkManager.getInstance(context)

        NativeFcmTokenSyncScheduler.enqueue(context)

        val workInfos = workManager.getWorkInfosForUniqueWork(
            NativeFcmTokenSyncScheduler.UNIQUE_WORK_NAME,
        ).get(10, TimeUnit.SECONDS)
        assertEquals(1, workInfos.size)
        val work = workInfos.single()
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, work.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(30), work.backoffDelayDuration)
        assertEquals(0, work.progress.keyValueMap.size)
        assertEquals(0, work.outputData.keyValueMap.size)
    }
}
