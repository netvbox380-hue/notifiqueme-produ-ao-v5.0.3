package work.notifique_me.nativeapp

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseException
import com.google.firebase.messaging.FirebaseMessaging
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeFcmTokenBinder
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** Runtime backend capability is authoritative; this worker may bind refreshed tokens. */
internal object NativeFcmTransportPolicy {
    const val ENABLED = true
}

/** Token is fetched from Firebase at execution time; it is never copied into Work Data. */
internal object NativeFcmTokenSyncScheduler {
    const val UNIQUE_WORK_NAME = "native-fcm-token-rebind"

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<NativeFcmTokenSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
    }
}

internal object NativeFcmTokenSyncPolicy {
    fun shouldRetry(error: Throwable): Boolean {
        var current: Throwable? = error
        val seen = HashSet<Throwable>()
        while (current != null && seen.add(current)) {
            when (current) {
                is IOException, is FirebaseException -> return true
                is NativeAuthException -> return current.httpStatus == 408 ||
                    current.httpStatus == 425 || current.httpStatus == 429 ||
                    current.httpStatus in 500..599
            }
            current = current.cause
        }
        return false
    }
}

internal enum class NativeFcmBindOutcome {
    BOUND,
    NOT_APPLICABLE,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE,
}

internal object NativeFcmDirectBinder {
    private const val FIREBASE_TOKEN_TIMEOUT_SECONDS = 15L

    /**
     * Fetches the active Firebase registration token and binds it directly to the current
     * authenticated installation on IO. Rotates once on HTTP 409 conflict.
     */
    fun bindNow(context: Context): NativeFcmBindOutcome {
        val app = context.applicationContext
        if (!NativeFcmTransportPolicy.ENABLED ||
            !NativeMessagingAvailability.hasDefaultApp(app) ||
            !NativeFcmTokenBinder.hasActiveInstallation(app)
        ) return NativeFcmBindOutcome.NOT_APPLICABLE
        return try {
            val messaging = FirebaseMessaging.getInstance()
            if (!NativeNotificationChannels.isPermissionAndChannelReady(app)) {
                // Stop automatic token generation and release the server-side token claim while
                // preserving the authenticated installation and its Inbox synchronization.
                messaging.isAutoInitEnabled = false
                NativeFcmTokenBinder.unbind(app)
                return NativeFcmBindOutcome.NOT_APPLICABLE
            }
            messaging.isAutoInitEnabled = true
            val token = Tasks.await(messaging.token, FIREBASE_TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            try {
                NativeFcmTokenBinder.bind(app, token)
            } catch (conflict: NativeAuthException) {
                if (conflict.httpStatus != 409) throw conflict
                // Stale FCM token bound to a prior account/installation: rotate and bind once.
                Tasks.await(messaging.deleteToken(), FIREBASE_TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                val freshToken = Tasks.await(messaging.token, FIREBASE_TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                NativeFcmTokenBinder.bind(app, freshToken)
            }
            NativeFcmBindOutcome.BOUND
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            NativeFcmBindOutcome.RETRYABLE_FAILURE
        } catch (_: java.util.concurrent.TimeoutException) {
            NativeFcmBindOutcome.RETRYABLE_FAILURE
        } catch (error: Exception) {
            if (NativeFcmTokenSyncPolicy.shouldRetry(error)) NativeFcmBindOutcome.RETRYABLE_FAILURE
            else NativeFcmBindOutcome.PERMANENT_FAILURE
        }
    }
}

internal class NativeFcmTokenSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : Worker(context, parameters) {
    override fun doWork(): Result = when (NativeFcmDirectBinder.bindNow(applicationContext)) {
        NativeFcmBindOutcome.BOUND, NativeFcmBindOutcome.NOT_APPLICABLE -> Result.success()
        NativeFcmBindOutcome.RETRYABLE_FAILURE -> Result.retry()
        NativeFcmBindOutcome.PERMANENT_FAILURE -> Result.failure()
    }
}
