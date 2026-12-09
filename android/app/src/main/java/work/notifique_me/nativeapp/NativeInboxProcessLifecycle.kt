package work.notifique_me.nativeapp

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner

/** Process-wide visibility gate: background notification sync must not race the visible Inbox. */
internal object NativeInboxProcessLifecycle {
    fun isForeground(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
}

/** Pure policy seam keeps foreground/background scheduling behavior deterministic in unit tests. */
internal object NativeInboxSyncExecutionPolicy {
    fun shouldDefer(isProcessForeground: Boolean): Boolean = isProcessForeground
}
