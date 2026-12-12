package work.notifique_me.nativeapp

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.VideoView
import work.notifique_me.nativeapp.api.NativeMediaPlayback

/**
 * Debug-only host for the private-media homologation test.
 *
 * The platform VideoView only starts preparing media once its Surface exists,
 * which requires the view to be attached to a real window. This Activity
 * exists solely in the debug source set (never shipped in release builds) and
 * binds the player through the same production helper used by the Inbox and
 * History players: [bindProtectedMedia].
 */
object MediaPlaybackProbe {
    @Volatile var prepared: Boolean = false
    @Volatile var duration: Int = 0
    @Volatile var error: String? = null

    fun reset() {
        prepared = false
        duration = 0
        error = null
    }
}

class MediaPlaybackHostActivity : Activity() {

    lateinit var videoView: VideoView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaPlaybackProbe.reset()

        val url = requireNotNull(intent.getStringExtra(EXTRA_URL)) { "missing media url" }
        val authorization = requireNotNull(intent.getStringExtra(EXTRA_AUTHORIZATION)) { "missing authorization" }

        videoView = VideoView(this)
        setContentView(videoView, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        videoView.bindProtectedMedia(
            NativeMediaPlayback(
                url,
                mapOf("Authorization" to authorization, "Cache-Control" to "no-store"),
            ),
        )
        videoView.setOnPreparedListener { player ->
            MediaPlaybackProbe.duration = player.duration
            MediaPlaybackProbe.prepared = true
        }
        videoView.setOnErrorListener { _, what, extra ->
            MediaPlaybackProbe.error = "MediaPlayer error $what/$extra"
            true
        }
    }

    override fun onDestroy() {
        videoView.stopPlayback()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "media_url"
        const val EXTRA_AUTHORIZATION = "media_authorization"
    }
}
