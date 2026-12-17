package work.notifique_me.nativeapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NativeInboxSyncSchedulerTest {
    @Test fun schedulesUniqueConnectedWork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(NativeInboxSyncScheduler.UNIQUE_WORK_NAME).result.get(10, TimeUnit.SECONDS)
        workManager.pruneWork().result.get(10, TimeUnit.SECONDS)

        NativeInboxSyncScheduler.enqueue(context)

        val workInfos = workManager.getWorkInfosForUniqueWork(
            NativeInboxSyncScheduler.UNIQUE_WORK_NAME,
        ).get(10, TimeUnit.SECONDS)
        assertEquals(1, workInfos.size)
        val work = workInfos.single()
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
    }
}
