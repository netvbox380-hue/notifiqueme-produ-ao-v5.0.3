package work.notifique_me.nativeapp

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeMessagingAvailabilityTest {
    @Test
    fun firebaseInitializationMatchesExplicitBuildConfiguration() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(BuildConfig.FIREBASE_CONFIGURED, NativeMessagingAvailability.hasDefaultApp(context))
        @Suppress("DEPRECATION")
        val info = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val metadata = info.metaData
        assertNotNull(metadata)
        assertEquals(false, metadata.getBoolean("firebase_messaging_auto_init_enabled", true))
        assertEquals(false, metadata.getBoolean("firebase_analytics_collection_enabled", true))
    }
}
