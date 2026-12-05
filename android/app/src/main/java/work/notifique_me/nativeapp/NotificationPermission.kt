package work.notifique_me.nativeapp

enum class NotificationPermissionState {
    GRANTED, REQUEST_REQUIRED, BLOCKED
}

/** Permission availability is not a claim of active push registration. */
fun notificationPermissionState(
    sdkInt: Int,
    notificationsEnabled: Boolean,
    runtimeGranted: Boolean,
    requestedBefore: Boolean,
    shouldShowRationale: Boolean,
): NotificationPermissionState {
    if (sdkInt < 33 || runtimeGranted) {
        return if (notificationsEnabled) NotificationPermissionState.GRANTED
        else NotificationPermissionState.BLOCKED
    }
    return if (!requestedBefore || shouldShowRationale) NotificationPermissionState.REQUEST_REQUIRED
    else NotificationPermissionState.BLOCKED
}
