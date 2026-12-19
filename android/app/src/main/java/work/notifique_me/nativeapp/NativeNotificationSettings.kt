package work.notifique_me.nativeapp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Notification channels and builders for Notifique-me native alerts.
 *
 * Uses a versioned HIGH-importance channel (`notifique_messages_v2`) so upgraded devices
 * receive real heads-up alerts, default system notification sound, vibration, and launcher
 * badge counts while automatically respecting DND, silent mode, volume, and OS preferences.
 * Lockscreen notifications always display a generic redacted publicVersion.
 */
internal object NativeNotificationChannels {
    const val LEGACY_MESSAGES_V1 = "notifique_messages_v1"
    const val MESSAGES = "notifique_messages_v2"
    const val GROUP_MESSAGES = "work.notifique_me.GROUP_MESSAGES"
    const val SUMMARY_TAG = "inbox-summary"
    const val SUMMARY_ID = 9001
    const val EXTRA_OPEN_INBOX = "open_inbox"
    const val EXTRA_OPEN_DELIVERY_ID = "open_delivery_id"
    const val EXTRA_OPEN_NOTIFICATION_ID = "open_notification_id"
    private val VIBRATION_PATTERN = longArrayOf(0L, 220L, 110L, 220L)
    private const val BRAND_NAVY = 0xFF0B1220.toInt()
    private const val BRAND_GREEN = 0xFF19C358.toInt()

    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Clean up the old IMPORTANCE_DEFAULT v1 channel so Android Settings only displays
        // the active high-importance channel.
        runCatching {
            if (manager.getNotificationChannel(LEGACY_MESSAGES_V1) != null) {
                manager.deleteNotificationChannel(LEGACY_MESSAGES_V1)
            }
        }
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            MESSAGES,
            "Mensagens e avisos",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alertas de novas mensagens e avisos do Notifique-me"
            setShowBadge(true)
            enableVibration(true)
            vibrationPattern = VIBRATION_PATTERN
            enableLights(true)
            lightColor = BRAND_GREEN
            setSound(soundUri, audioAttributes)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * Builds an individual message alert. Lockscreen `publicVersion` is always generic redacted
     * text; when unlocked and authenticated content is provided, displays the message title and
     * summary, with a deep-link PendingIntent targeting the exact delivery.
     */
    fun buildMessageAlert(
        context: Context,
        deliveryId: Long? = null,
        notificationId: Long? = null,
        title: String? = null,
        body: String? = null,
        unreadCount: Int = 1,
    ): Notification {
        ensure(context)
        val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Notifique-me"
        val displayBody = body?.trim()?.takeIf { it.isNotEmpty() } ?: "Você tem um novo aviso."
        val redacted = NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_n)
            .setColor(BRAND_NAVY)
            .setContentTitle("Notifique-me")
            .setContentText("Abra o aplicativo para consultar seus avisos.")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        val builder = NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_n)
            .setColor(BRAND_NAVY)
            .setContentTitle(displayTitle)
            .setContentText(displayBody)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(redacted)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setNumber(unreadCount.coerceAtLeast(1))
            .setGroup(GROUP_MESSAGES)
        if (displayBody.length > 48) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
        }
        if (deliveryId != null) {
            require(deliveryId > 0)
            val requestCode = (deliveryId and 0x7FFFFFFFL).toInt().coerceAtLeast(1)
            val openApp = PendingIntent.getActivity(
                context,
                requestCode,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(EXTRA_OPEN_INBOX, true)
                    putExtra(EXTRA_OPEN_DELIVERY_ID, deliveryId)
                    if (notificationId != null && notificationId > 0) {
                        putExtra(EXTRA_OPEN_NOTIFICATION_ID, notificationId)
                    }
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(openApp)
        }
        return builder.build()
    }

    /** Silent group summary keeping multiple alerts grouped and launcher badge count synchronized. */
    fun buildSummaryNotification(context: Context, unreadCount: Int): Notification {
        ensure(context)
        val count = unreadCount.coerceAtLeast(1)
        val openInbox = PendingIntent.getActivity(
            context,
            SUMMARY_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_INBOX, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val label = if (count == 1) "1 mensagem não lida" else "$count mensagens não lidas"
        val redacted = NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_n)
            .setColor(BRAND_NAVY)
            .setContentTitle("Notifique-me")
            .setContentText("Abra o aplicativo para consultar seus avisos.")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        return NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_n)
            .setColor(BRAND_NAVY)
            .setContentTitle("Notifique-me")
            .setContentText(label)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(redacted)
            .setNumber(count)
            .setGroup(GROUP_MESSAGES)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            // The summary is a badge/grouping aid, not a second audible alert.
            // setOnlyAlertOnce alone does not silence the notification itself.
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(openInbox)
            .build()
    }

    fun channelEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.getNotificationChannel(MESSAGES)?.importance?.let {
            it != NotificationManager.IMPORTANCE_NONE
        } ?: false
    }

    fun isPermissionAndChannelReady(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensure(context)
        val runtimeGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return notificationTransportAllowed(
            Build.VERSION.SDK_INT, manager.areNotificationsEnabled(), runtimeGranted, channelEnabled(context),
        )
    }
}

@Composable
internal fun NativeNotificationSettings(
    onRegister: () -> Unit,
    onRevoke: () -> Unit,
    canRegister: Boolean = true,
    isRegistered: Boolean = false,
    onPermissionGranted: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity ?: return
    val owner = LocalLifecycleOwner.current
    val preferences = remember(context) { context.getSharedPreferences("notification_permission", Context.MODE_PRIVATE) }
    var status by remember { mutableStateOf(NotificationPermissionState.BLOCKED) }
    var channelEnabled by remember { mutableStateOf(false) }
    var channelImportance by remember { mutableStateOf(NotificationManager.IMPORTANCE_HIGH) }
    var messagingAvailable by remember { mutableStateOf(false) }
    var deliveryReady by remember { mutableStateOf(false) }

    fun update() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nextStatus = notificationPermissionState(
            Build.VERSION.SDK_INT, manager.areNotificationsEnabled(), granted,
            preferences.getBoolean("requested", false),
            Build.VERSION.SDK_INT >= 33 && activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS),
        )
        val becameGranted = status != NotificationPermissionState.GRANTED && nextStatus == NotificationPermissionState.GRANTED
        status = nextStatus
        channelEnabled = NativeNotificationChannels.channelEnabled(context)
        channelImportance = manager.getNotificationChannel(NativeNotificationChannels.MESSAGES)?.importance
            ?: NotificationManager.IMPORTANCE_NONE
        messagingAvailable = NativeMessagingAvailability.hasDefaultApp(context)
        val readyNow = notificationTransportAllowed(
            Build.VERSION.SDK_INT, manager.areNotificationsEnabled(), granted, channelEnabled,
        )
        val becameReady = !deliveryReady && readyNow
        deliveryReady = readyNow
        if ((becameGranted || becameReady) && canRegister) onPermissionGranted()
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        update()
        if (granted && canRegister) onPermissionGranted()
    }
    DisposableEffect(owner, context) {
        NativeNotificationChannels.ensure(context)
        update()
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) update() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Text("Notificações", style = MaterialTheme.typography.titleMedium)
    Text(when {
        status == NotificationPermissionState.REQUEST_REQUIRED -> "Permissão ainda não concedida."
        status == NotificationPermissionState.BLOCKED && isRegistered ->
            "Notificações bloqueadas pelo Android. O registro deste aparelho continua ativo."
        status == NotificationPermissionState.BLOCKED -> "Notificações bloqueadas pelo Android."
        !channelEnabled && isRegistered ->
            "Canal de notificações desativado. O registro deste aparelho continua ativo."
        !channelEnabled -> "Canal de mensagens desativado."
        channelImportance < NotificationManager.IMPORTANCE_DEFAULT ->
            "Canal configurado como silencioso no Android. Ajuste nas configurações do sistema para ouvir alertas."
        isRegistered -> "Alertas ativos com som, vibração e badge. Este aparelho está registrado."
        else -> "Permissão local concedida. Este aparelho ainda não foi registrado."
    })
    if (!messagingAvailable) {
        Text("Serviço de notificações remotas não configurado nesta versão.")
    }
    if (!canRegister) {
        Text("Este registro foi revogado. Saia da conta e entre novamente antes de registrar o aparelho.")
    }
    Button(onClick = onRegister, enabled = canRegister && status == NotificationPermissionState.GRANTED && channelEnabled) {
        Text(if (isRegistered) "Atualizar registro" else "Registrar instalação")
    }
    if (isRegistered) {
        Button(onClick = onRevoke) { Text("Revogar registro") }
    }
    if (status == NotificationPermissionState.REQUEST_REQUIRED && Build.VERSION.SDK_INT >= 33) {
        Button(onClick = {
            preferences.edit().putBoolean("requested", true).apply()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }) { Text("Permitir notificações") }
    } else if (status == NotificationPermissionState.BLOCKED || !channelEnabled || channelImportance < NotificationManager.IMPORTANCE_DEFAULT) {
        Button(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("Configurações de notificações") }
    }
}
