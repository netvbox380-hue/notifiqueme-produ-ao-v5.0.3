package work.notifique_me.nativeapp

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import work.notifique_me.nativeapp.auth.KeystoreSessionStore
import work.notifique_me.nativeapp.auth.NativeAuthApi
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeInboxPage
import work.notifique_me.nativeapp.auth.NativeInboxRemote
import work.notifique_me.nativeapp.auth.NativeSession
import work.notifique_me.nativeapp.auth.NativeSessionManager
import work.notifique_me.nativeapp.auth.SessionRemote
import work.notifique_me.nativeapp.auth.SessionStore
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Enqueues one network-constrained reconciliation without putting credentials or content in Work Data. */
internal object NativeInboxSyncScheduler {
    const val UNIQUE_WORK_NAME = "native-inbox-authenticated-sync"
    const val PERIODIC_WORK_NAME = "native-inbox-authenticated-periodic-sync"

    /** Eventual recovery path independent of FCM; WorkManager enforces the 15-minute minimum. */
    fun ensurePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<NativeInboxPeriodicSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request,
        )
    }

    fun cancelPeriodic(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK_NAME)
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(UNIQUE_WORK_NAME)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
    }

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<NativeInboxSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

internal enum class NativeInboxSyncOutcome { SUCCESS, RETRY, FAILURE }

/** HTTP and transport failures are classified without logging response bodies or credentials. */
internal object NativeInboxSyncPolicy {
    fun shouldRetry(error: Throwable): Boolean = when (error) {
        is IOException -> true
        is NativeAuthException -> error.httpStatus == 408 ||
            error.httpStatus == 425 || error.httpStatus == 429 || error.httpStatus in 500..599
        else -> false
    }
}

internal class NativeInboxSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : Worker(context, parameters) {
    override fun doWork(): Result {
        if (NativeInboxSyncExecutionPolicy.shouldDefer(NativeInboxProcessLifecycle.isForeground())) return Result.retry()
        return when (NativeInboxSyncCoordinator.run { NativeInboxSyncRunner.run(applicationContext) }) {
            NativeInboxSyncOutcome.SUCCESS -> Result.success()
            NativeInboxSyncOutcome.RETRY -> Result.retry()
            NativeInboxSyncOutcome.FAILURE -> Result.failure()
        }
    }
}

internal class NativeInboxPeriodicSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : Worker(context, parameters) {
    override fun doWork(): Result {
        // The visible Inbox owns foreground refresh; periodic recovery must not advance
        // the notification watermark until the app has left the foreground.
        if (NativeInboxSyncExecutionPolicy.shouldDefer(NativeInboxProcessLifecycle.isForeground())) {
            return Result.retry()
        }
        return when (NativeInboxSyncCoordinator.run { NativeInboxSyncRunner.run(applicationContext) }) {
            NativeInboxSyncOutcome.SUCCESS -> Result.success()
            NativeInboxSyncOutcome.RETRY -> Result.retry()
            NativeInboxSyncOutcome.FAILURE -> Result.failure()
        }
    }
}

/** Reopens the encrypted vault for every run and never persists inbox response data. */
internal object NativeInboxSyncRunner {
    private const val MAX_NOTIFICATION_PAGES = 10 // Bounded execution; continuation resumes from a persisted cursor.

    /**
     * Seeds or advances the persisted delivery watermark from foreground Inbox / registration
     * so the very first message arriving after enrollment is never swallowed as baseline, and
     * items already seen/alerted in foreground are never re-alerted in background.
     */
    fun syncWatermarkFromForeground(context: Context, maxDeliveryId: Long) {
        if (maxDeliveryId < 0L) return
        val session = runCatching { KeystoreSessionStore(context.applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending || it.installationRevoked } ?: return
        val installationId = session.installationId ?: return
        val store = SharedPreferencesNativeInboxProgressStore(context.applicationContext)
        // Storage failures must reach the caller. Advancing in-memory foreground state while
        // silently losing this durable watermark would suppress the background recovery retry.
        val current = store.read(installationId)
        val nextWatermark = maxOf(current.watermark, maxDeliveryId)
        if (!current.initialized || nextWatermark > current.watermark || current.scanActive) {
            store.write(
                installationId,
                NativeInboxProgressState(initialized = true, watermark = nextWatermark),
            )
        }
    }

    fun run(context: Context): NativeInboxSyncOutcome {
        val origin = BuildConfig.API_ORIGIN
        // CI/debug builds without an explicitly configured API remain usable and do not retry forever.
        if (origin.isBlank()) return NativeInboxSyncOutcome.SUCCESS

        val api = try {
            NativeAuthApi(origin)
        } catch (_: Exception) {
            return NativeInboxSyncOutcome.FAILURE
        }
        return run(
            origin,
            KeystoreSessionStore(context.applicationContext),
            api,
            api,
            progressStore = SharedPreferencesNativeInboxProgressStore(context.applicationContext),
            shouldDefer = { NativeInboxProcessLifecycle.isForeground() },
        ) { page ->
            // Dispatch failures propagate as IOException so the runner preserves this page cursor
            // and WorkManager retries. Permission/channel denial remains an intentional no-op.
            NativeInboxNotificationDispatcher.dispatch(context.applicationContext, page)
        }
    }

    /** Dependency seam keeps runner behavior testable without Android Keystore or production credentials. */
    internal fun run(
        origin: String,
        store: SessionStore,
        sessionRemote: SessionRemote,
        inboxRemote: NativeInboxRemote,
        progressStore: NativeInboxProgressStore = InMemoryNativeInboxProgressStore(),
        shouldDefer: () -> Boolean = { false },
        onInboxPage: (NativeInboxPage) -> Unit = {},
    ): NativeInboxSyncOutcome {
        if (origin.isBlank()) return NativeInboxSyncOutcome.SUCCESS
        val manager = NativeSessionManager(sessionRemote, store)

        val session = try {
            manager.current()
        } catch (_: Exception) {
            return NativeInboxSyncOutcome.FAILURE
        } ?: return NativeInboxSyncOutcome.SUCCESS

        // A session without the server-issued installation binding is not eligible for background sync.
        val installationId = session.installationId
        if (installationId == null || session.installationRevoked || manager.hasPendingLogout()) {
            return NativeInboxSyncOutcome.SUCCESS
        }

        return try {
            var inboxSession = manager.refreshIfNeeded()

            // Access tokens can expire or be revoked while a multi-page reconciliation is running.
            // Recover one 401 per page through the manager's serialized single-use refresh rotation.
            fun fetchPage(beforeDeliveryId: Long?): NativeInboxPage {
                return try {
                    inboxRemote.inbox(inboxSession, limit = 50, beforeDeliveryId = beforeDeliveryId)
                } catch (unauthorized: NativeAuthException) {
                    if (!unauthorized.isUnauthorized) throw unauthorized
                    inboxSession = manager.refreshIfNeeded(inboxSession.accessToken)
                    inboxRemote.inbox(inboxSession, limit = 50, beforeDeliveryId = beforeDeliveryId)
                }
            }

            var firstPage: NativeInboxPage? = null
            var progress = progressStore.read(installationId)
            if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
            if (!progress.initialized) {
                val baselinePage = fetchPage(null)
                val baseline = baselinePage.items.maxOfOrNull { it.deliveryId } ?: 0L
                if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                progressStore.write(installationId, NativeInboxProgressState(initialized = true, watermark = baseline))
                return NativeInboxSyncOutcome.SUCCESS
            }

            if (!progress.scanActive) {
                val newestPage = fetchPage(null)
                firstPage = newestPage
                val newestId = newestPage.items.maxOfOrNull { it.deliveryId } ?: progress.watermark
                if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                if (newestId <= progress.watermark) return NativeInboxSyncOutcome.SUCCESS
                progress = NativeInboxProgressState(true, progress.watermark, true, newestId, null)
                progressStore.write(installationId, progress)
            }

            var pagesProcessed = 0
            while (pagesProcessed < MAX_NOTIFICATION_PAGES) {
                val currentPage = firstPage ?: fetchPage(progress.beforeDeliveryId)
                firstPage = null
                val pageMaximum = currentPage.items.maxOfOrNull { it.deliveryId } ?: progress.scanTarget
                if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                if (pageMaximum > progress.scanTarget) {
                    progress = progress.copy(scanTarget = pageMaximum)
                    progressStore.write(installationId, progress)
                }
                val newerItems = currentPage.items.filter { it.deliveryId > progress.watermark }
                if (newerItems.isNotEmpty()) {
                    if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                    val delivered = manager.runIfInstallationActive(installationId) {
                        onInboxPage(currentPage.copy(items = newerItems))
                    }
                    if (!delivered) return NativeInboxSyncOutcome.SUCCESS
                }
                // The process may have entered foreground while the page was being dispatched.
                // Leave the persisted cursor untouched; replay is safe through notification dedup.
                if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                pagesProcessed++
                val cursor = currentPage.nextBeforeDeliveryId
                if (cursor == null || cursor <= progress.watermark) {
                    if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                    progressStore.write(installationId, NativeInboxProgressState(
                        initialized = true, watermark = maxOf(progress.watermark, progress.scanTarget),
                    ))
                    return NativeInboxSyncOutcome.SUCCESS
                }
                if (shouldDefer()) return NativeInboxSyncOutcome.RETRY
                progress = progress.copy(beforeDeliveryId = cursor)
                progressStore.write(installationId, progress)
            }
            NativeInboxSyncOutcome.RETRY
        } catch (error: Exception) {
            if (NativeInboxSyncPolicy.shouldRetry(error)) NativeInboxSyncOutcome.RETRY
            else NativeInboxSyncOutcome.FAILURE
        }
    }
}
