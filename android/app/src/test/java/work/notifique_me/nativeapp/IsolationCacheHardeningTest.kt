package work.notifique_me.nativeapp

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IsolationCacheHardeningTest {

    @Test
    fun authenticatedMediaCacheClearIncrementsEpochToBlockWriteAfterClear() {
        val before = NativeAuthenticatedMediaCache.currentEpoch()
        NativeAuthenticatedMediaCache.clear()
        val after = NativeAuthenticatedMediaCache.currentEpoch()
        assertTrue("Expected epoch to advance on clear()", after > before)
    }
}
