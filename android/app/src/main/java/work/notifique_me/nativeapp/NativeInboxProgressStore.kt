package work.notifique_me.nativeapp

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.util.UUID
import java.util.zip.CRC32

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

internal class NativeInboxProgressException : IOException("Could not read or persist inbox notification progress")

internal interface NativeInboxProgressStore {
    fun read(installationId: String): NativeInboxProgressState
    fun write(installationId: String, state: NativeInboxProgressState)
}

internal class InMemoryNativeInboxProgressStore : NativeInboxProgressStore {
    private val states = mutableMapOf<String, NativeInboxProgressState>()
    @Synchronized override fun read(installationId: String) = states[installationId] ?: NativeInboxProgressState()
    @Synchronized override fun write(installationId: String, state: NativeInboxProgressState) { states[installationId] = state }
}

/**
 * Uses two alternating, checksummed snapshots. A torn/corrupt newest write falls back to the
 * previous committed snapshot; if persisted snapshots exist but none is valid, fail closed
 * rather than silently resetting the watermark and suppressing or replaying notifications.
 */
internal class SharedPreferencesNativeInboxProgressStore(context: Context) : NativeInboxProgressStore {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun read(installationId: String): NativeInboxProgressState = synchronized(processLock) {
        readSnapshot(keyPrefix(installationId)).state
    }

    override fun write(installationId: String, state: NativeInboxProgressState) = synchronized(processLock) {
        val prefix = keyPrefix(installationId)
        val current = readSnapshot(prefix)
        val targetSlot = when (current.slot) {
            SLOT_A -> SLOT_B
            SLOT_B -> SLOT_A
            else -> SLOT_A
        }
        val sequence = current.sequence + 1L
        if (sequence <= 0L) throw NativeInboxProgressException()
        val values = Snapshot(sequence, state, targetSlot)
        val slotPrefix = prefix + targetSlot + "_"
        val editor = preferences.edit()
            .putLong(slotPrefix + "version", SCHEMA_VERSION)
            .putLong(slotPrefix + "sequence", sequence)
            .putBoolean(slotPrefix + "initialized", state.initialized)
            .putLong(slotPrefix + "watermark", state.watermark)
            .putBoolean(slotPrefix + "scan_active", state.scanActive)
            .putLong(slotPrefix + "scan_target", state.scanTarget)
            .putBoolean(slotPrefix + "has_cursor", state.beforeDeliveryId != null)
            .putLong(slotPrefix + "cursor", state.beforeDeliveryId ?: 0L)
            .putLong(slotPrefix + "checksum", checksum(sequence, state))
        if (!editor.commit()) throw NativeInboxProgressException()
    }

    private fun readSnapshot(prefix: String): Snapshot {
        val a = readSlot(prefix, SLOT_A)
        val b = readSlot(prefix, SLOT_B)
        if (a != null || b != null) {
            return listOfNotNull(a, b).maxBy { it.sequence }
        }

        val anySlotData = SLOT_KEYS.any { slot ->
            SLOT_FIELDS.any { preferences.contains(prefix + slot + "_" + it) }
        }
        if (anySlotData) throw NativeInboxProgressException()

        // One-time migration from the original unversioned keys. Keep them intact until the
        // first new snapshot is committed, so an interrupted migration never destroys progress.
        val legacyKeys = listOf("initialized", "watermark", "scan_active", "scan_target", "cursor")
        if (legacyKeys.any { preferences.contains(prefix + it) }) {
            val legacy = try {
                val initialized = preferences.getBoolean(prefix + "initialized", false)
                val watermark = preferences.getLong(prefix + "watermark", 0L)
                val active = preferences.getBoolean(prefix + "scan_active", false)
                val target = preferences.getLong(prefix + "scan_target", 0L)
                val cursor = if (preferences.contains(prefix + "cursor")) {
                    preferences.getLong(prefix + "cursor", 0L)
                } else null
                NativeInboxProgressState(initialized, watermark, active, target, cursor)
            } catch (_: Exception) {
                throw NativeInboxProgressException()
            }
            return Snapshot(0L, legacy, null)
        }
        return Snapshot(0L, NativeInboxProgressState(), null)
    }

    private fun readSlot(prefix: String, slot: String): Snapshot? {
        val key = prefix + slot + "_"
        if (!SLOT_FIELDS.all { preferences.contains(key + it) }) return null
        return try {
            val version = preferences.getLong(key + "version", -1L)
            if (version != SCHEMA_VERSION) return null
            val sequence = preferences.getLong(key + "sequence", -1L)
            if (sequence <= 0L) return null
            val hasCursor = preferences.getBoolean(key + "has_cursor", false)
            val cursorValue = preferences.getLong(key + "cursor", 0L)
            val state = NativeInboxProgressState(
                initialized = preferences.getBoolean(key + "initialized", false),
                watermark = preferences.getLong(key + "watermark", -1L),
                scanActive = preferences.getBoolean(key + "scan_active", false),
                scanTarget = preferences.getLong(key + "scan_target", -1L),
                beforeDeliveryId = if (hasCursor) cursorValue else null,
            )
            if (preferences.getLong(key + "checksum", Long.MIN_VALUE) != checksum(sequence, state)) return null
            Snapshot(sequence, state, slot)
        } catch (_: Exception) {
            null
        }
    }

    private fun checksum(sequence: Long, state: NativeInboxProgressState): Long {
        val canonical = listOf(
            SCHEMA_VERSION.toString(),
            sequence.toString(),
            state.initialized.toString(),
            state.watermark.toString(),
            state.scanActive.toString(),
            state.scanTarget.toString(),
            state.beforeDeliveryId?.toString() ?: "-",
        ).joinToString("|")
        val crc = CRC32()
        crc.update(canonical.toByteArray(Charsets.UTF_8))
        return crc.value
    }

    private fun keyPrefix(installationId: String): String {
        val canonical = UUID.fromString(installationId).toString()
        require(canonical == installationId)
        return "installation:" + canonical + ":"
    }

    private data class Snapshot(
        val sequence: Long,
        val state: NativeInboxProgressState,
        val slot: String?,
    )

    companion object {
        const val PREFERENCES = "native_inbox_notification_progress"
        const val SCHEMA_VERSION = 1L
        const val SLOT_A = "slot_a"
        const val SLOT_B = "slot_b"
        val SLOT_KEYS = listOf(SLOT_A, SLOT_B)
        val SLOT_FIELDS = listOf(
            "version", "sequence", "initialized", "watermark", "scan_active",
            "scan_target", "has_cursor", "cursor", "checksum",
        )
        val processLock = Any()

        fun clearAll(context: Context) {
            synchronized(processLock) {
                runCatching {
                    context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                        .edit().clear().commit()
                }
            }
        }
    }
}
