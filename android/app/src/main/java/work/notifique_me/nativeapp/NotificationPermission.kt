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

/** FCM delivery is enabled only when Android can present notifications to the user. */
internal fun notificationTransportAllowed(
    sdkInt: Int,
    notificationsEnabled: Boolean,
    runtimeGranted: Boolean,
    channelEnabled: Boolean,
): Boolean = notificationsEnabled && channelEnabled && (sdkInt < 33 || runtimeGranted)
