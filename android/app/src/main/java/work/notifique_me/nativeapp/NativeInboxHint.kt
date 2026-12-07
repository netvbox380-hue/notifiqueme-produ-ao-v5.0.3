package work.notifique_me.nativeapp

/** FCM is an untrusted wake-up hint, never an authorization or message source. */
internal object NativeInboxHint {
    private val installationId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun parse(data: Map<String, String>, hasNotificationPayload: Boolean): String? {
        if (hasNotificationPayload || data.keys != setOf("kind", "installationId")) return null
        if (data["kind"] != "inbox_changed") return null
        return data["installationId"]?.takeIf { installationId.matches(it) }
    }

    /** Until enrollment is linked to the authenticated vault, no hint may
     * authorize a notification, network request or local state change.
     */
    fun admits(data: Map<String, String>, hasNotificationPayload: Boolean, activeInstallationId: String?): Boolean {
        val received = parse(data, hasNotificationPayload) ?: return false
        return activeInstallationId != null && received == activeInstallationId
    }
}
