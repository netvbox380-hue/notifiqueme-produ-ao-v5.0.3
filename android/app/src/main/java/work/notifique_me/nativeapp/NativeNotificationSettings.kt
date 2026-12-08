package work.notifique_me.nativeapp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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

/** This channel is local infrastructure only. No remote subscription or delivery claim. */
internal object NativeNotificationChannels {
    const val MESSAGES = "notifique_messages_v1"

    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            MESSAGES, "Mensagens e avisos", NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Avisos do Notifique-me"
        })
    }

    /** Generic text only; sensitive title/content never appears on the lock screen or notification shade. */
    fun buildMessageAlert(context: Context, deliveryId: Long? = null): Notification {
        ensure(context)
        val redacted = Notification.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Notifique-me")
            .setContentText("Abra o aplicativo para consultar seus avisos.")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
        val builder = Notification.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Notifique-me")
            .setContentText("Você tem um novo aviso.")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(redacted)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        if (deliveryId != null) {
            require(deliveryId > 0)
            val openApp = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("open_inbox", true)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(openApp)
        }
        return builder.build()
    }

    fun channelEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.getNotificationChannel(MESSAGES)?.importance?.let {
            it != NotificationManager.IMPORTANCE_NONE
        } ?: false
    }
}

@Composable
internal fun NativeNotificationSettings(onRegister: () -> Unit, onRevoke: () -> Unit, canRegister: Boolean = true, isRegistered: Boolean = false) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity ?: return
    val owner = LocalLifecycleOwner.current
    val preferences = remember(context) { context.getSharedPreferences("notification_permission", Context.MODE_PRIVATE) }
    var status by remember { mutableStateOf(NotificationPermissionState.BLOCKED) }
    var channelEnabled by remember { mutableStateOf(false) }
    var messagingAvailable by remember { mutableStateOf(false) }

    fun update() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        status = notificationPermissionState(
            Build.VERSION.SDK_INT, manager.areNotificationsEnabled(), granted,
            preferences.getBoolean("requested", false),
            Build.VERSION.SDK_INT >= 33 && activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS),
        )
        channelEnabled = NativeNotificationChannels.channelEnabled(context)
        messagingAvailable = NativeMessagingAvailability.hasDefaultApp(context)
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { update() }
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
        isRegistered -> "Permissão local concedida. Este aparelho está registrado; a entrega remota continua desativada nesta versão."
        else -> "Permissão local concedida. Este aparelho ainda não foi registrado."
    })
    if (!messagingAvailable) {
        Text("Serviço de notificações remotas não configurado nesta versão.")
    }
    if (!canRegister) {
        Text("Este registro foi revogado. Saia da conta e entre novamente antes de registrar o aparelho.")
    }
    Button(onClick = onRegister, enabled = canRegister && messagingAvailable && status == NotificationPermissionState.GRANTED && channelEnabled) {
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
    } else if (status == NotificationPermissionState.BLOCKED || !channelEnabled) {
        Button(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("Configurações de notificações") }
    }
}
