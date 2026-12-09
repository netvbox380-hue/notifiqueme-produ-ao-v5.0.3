package work.notifique_me.nativeapp

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException

/** Stores only numeric delivery cursors, never inbox content or credentials. */
internal data class NativeInboxProgressState(
    val initialized: Boolean = false,
    val watermark: Long = 0L,
    val scanActive: Boolean = false,
    val scanTarget: Long = 0L,
    val beforeDeliveryId: Long? = null,
) {
    init {
        require(watermark >= 0L && scanTarget >= 0L)
        require(beforeDeliveryId == null || beforeDeliveryId > 0L)
        require(scanActive || (scanTarget == 0L && beforeDeliveryId == null))
    }
}

internal class NativeInboxProgressException : IOException("Could not persist inbox notification progress")

internal interface NativeInboxProgressStore {
    fun read(installationId: String): NativeInboxProgressState
    fun write(installationId: String, state: NativeInboxProgressState)
}

internal class InMemoryNativeInboxProgressStore : NativeInboxProgressStore {
    private val states = mutableMapOf<String, NativeInboxProgressState>()
    @Synchronized override fun read(installationId: String) = states[installationId] ?: NativeInboxProgressState()
    @Synchronized override fun write(installationId: String, state: NativeInboxProgressState) { states[installationId] = state }
}

internal class SharedPreferencesNativeInboxProgressStore(context: Context) : NativeInboxProgressStore {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @Synchronized override fun read(installationId: String): NativeInboxProgressState {
        val prefix = keyPrefix(installationId)
        val initialized = preferences.getBoolean(prefix + "initialized", false)
        val watermark = preferences.getLong(prefix + "watermark", 0L).coerceAtLeast(0L)
        val active = preferences.getBoolean(prefix + "scan_active", false)
        val target = preferences.getLong(prefix + "scan_target", 0L).coerceAtLeast(0L)
        val cursor = if (preferences.contains(prefix + "cursor")) preferences.getLong(prefix + "cursor", 0L) else null
        return runCatching { NativeInboxProgressState(initialized, watermark, active, target, cursor) }
            .getOrElse { NativeInboxProgressState() }
    }

    @Synchronized override fun write(installationId: String, state: NativeInboxProgressState) {
        val prefix = keyPrefix(installationId)
        val editor = preferences.edit()
            .putBoolean(prefix + "initialized", state.initialized)
            .putLong(prefix + "watermark", state.watermark)
            .putBoolean(prefix + "scan_active", state.scanActive)
            .putLong(prefix + "scan_target", state.scanTarget)
        if (state.beforeDeliveryId == null) editor.remove(prefix + "cursor")
        else editor.putLong(prefix + "cursor", state.beforeDeliveryId)
        if (!editor.commit()) throw NativeInboxProgressException()
    }

    private fun keyPrefix(installationId: String): String {
        val canonical = java.util.UUID.fromString(installationId).toString()
        require(canonical == installationId)
        return "installation:" + canonical + ":"
    }

    private companion object { const val PREFERENCES = "native_inbox_notification_progress" }
}