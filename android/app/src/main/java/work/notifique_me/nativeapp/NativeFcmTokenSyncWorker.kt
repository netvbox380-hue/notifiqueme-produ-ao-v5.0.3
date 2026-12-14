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

internal class NativeFcmTokenSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : Worker(context, parameters) {
    override fun doWork(): Result {
        if (!NativeFcmTransportPolicy.ENABLED ||
            !NativeMessagingAvailability.hasDefaultApp(applicationContext) ||
            !NativeFcmTokenBinder.hasActiveInstallation(applicationContext)) return Result.success()
        return try {
            val messaging = FirebaseMessaging.getInstance()
            val token = Tasks.await(messaging.token)
            try {
                NativeFcmTokenBinder.bind(applicationContext, token)
            } catch (conflict: NativeAuthException) {
                if (conflict.httpStatus != 409) throw conflict
                // Stale FCM token bound to a prior account/installation: rotate and bind once.
                Tasks.await(messaging.deleteToken())
                val freshToken = Tasks.await(messaging.token)
                NativeFcmTokenBinder.bind(applicationContext, freshToken)
            }
            Result.success()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            Result.retry()
        } catch (error: Exception) {
            if (NativeFcmTokenSyncPolicy.shouldRetry(error)) Result.retry() else Result.failure()
        }
    }
}
