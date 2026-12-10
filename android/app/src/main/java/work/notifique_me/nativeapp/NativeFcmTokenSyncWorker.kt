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

/** FCM delivery is intentionally disabled until the backend transport is production-ready. */
internal object NativeFcmTransportPolicy {
    const val ENABLED = false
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
            val token = Tasks.await(FirebaseMessaging.getInstance().token)
            NativeFcmTokenBinder.bind(applicationContext, token)
            Result.success()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            Result.retry()
        } catch (error: Exception) {
            if (NativeFcmTokenSyncPolicy.shouldRetry(error)) Result.retry() else Result.failure()
        }
    }
}
