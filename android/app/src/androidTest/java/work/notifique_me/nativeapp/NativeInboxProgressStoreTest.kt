package work.notifique_me.nativeapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeInboxProgressStoreTest {
    private val firstInstallation = "123e4567-e89b-12d3-a456-426614174000"
    private val secondInstallation = "123e4567-e89b-12d3-a456-426614174001"
    private val preferencesName = "native_inbox_notification_progress"

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun clearProgress() {
        context.getSharedPreferences(preferencesName, android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun scanProgressSurvivesStoreRecreation() {
        val expected = NativeInboxProgressState(
            initialized = true,
            watermark = 12L,
            scanActive = true,
            scanTarget = 99L,
            beforeDeliveryId = 50L,
        )

        SharedPreferencesNativeInboxProgressStore(context).write(firstInstallation, expected)

        val reopenedStore = SharedPreferencesNativeInboxProgressStore(context)
        assertEquals(expected, reopenedStore.read(firstInstallation))
    }

    @Test
    fun progressIsIsolatedByInstallation() {
        val store = SharedPreferencesNativeInboxProgressStore(context)
        store.write(firstInstallation, NativeInboxProgressState(initialized = true, watermark = 42L))
        store.write(secondInstallation, NativeInboxProgressState(initialized = true, watermark = 7L))

        assertEquals(42L, store.read(firstInstallation).watermark)
        assertEquals(7L, store.read(secondInstallation).watermark)
    }

    @Test
    fun completingScanRemovesPersistedCursorAndRetainsWatermark() {
        val store = SharedPreferencesNativeInboxProgressStore(context)
        store.write(
            firstInstallation,
            NativeInboxProgressState(true, 12L, true, 99L, 50L),
        )

        store.write(
            firstInstallation,
            NativeInboxProgressState(initialized = true, watermark = 99L),
        )

        val completed = SharedPreferencesNativeInboxProgressStore(context).read(firstInstallation)
        assertTrue(completed.initialized)
        assertEquals(99L, completed.watermark)
        assertFalse(completed.scanActive)
        assertEquals(0L, completed.scanTarget)
        assertEquals(null, completed.beforeDeliveryId)
    }

    @Test
    fun persistedProgressContainsOnlyPrimitiveCursorMetadata() {
        SharedPreferencesNativeInboxProgressStore(context).write(
            firstInstallation,
            NativeInboxProgressState(true, 99L, true, 120L, 80L),
        )

        val values = context.getSharedPreferences(preferencesName, android.content.Context.MODE_PRIVATE)
            .all.values
        assertTrue(values.isNotEmpty())
        assertTrue(values.all { it is Boolean || it is Long })
    }
}
