package work.notifique_me.nativeapp

/** FCM is an untrusted wake-up hint; generic system alert text is never message content. */
internal object NativeInboxHint {
    private val installationId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun parse(data: Map<String, String>): String? {
        if (data.keys != setOf("kind", "installationId")) return null
        if (data["kind"] != "inbox_changed") return null
        return data["installationId"]?.takeIf { installationId.matches(it) }
    }

    /** A hint only wakes the already-bound local session; it never authorizes message access. */
    fun admits(data: Map<String, String>, activeInstallationId: String?): Boolean {
        // The data contract is the sole admission signal and is always installation-bound.
        val received = parse(data) ?: return false
        return activeInstallationId != null && received == activeInstallationId
    }
}
