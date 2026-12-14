package work.notifique_me.nativeapp

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import work.notifique_me.nativeapp.api.NativeMediaPlayback

@Composable
internal fun NativeImagePreview(bytes: ByteArray, title: String) {
    AsyncImage(
        model = bytes,
        contentDescription = title,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("native-image-preview"),
    )
}

/**
 * Single production binding for protected media: the URL and the in-memory
 * Authorization/x-native-device headers are handed to the platform player,
 * which issues its own metadata and byte-range requests.
 */
internal fun VideoView.bindProtectedMedia(playback: NativeMediaPlayback) {
    setVideoURI(Uri.parse(playback.url), playback.headers)
}

@Composable
internal fun NativeMediaPlayer(playback: NativeMediaPlayback, isAudio: Boolean) {
    var videoView by remember(playback.url, playback.headers) { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember(playback.url) { mutableStateOf(false) }
    var playbackError by remember(playback.url) { mutableStateOf<String?>(null) }

    DisposableEffect(playback.url) {
        onDispose {
            videoView?.stopPlayback()
            videoView = null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    tag = playback.url
                    bindProtectedMedia(playback)
                    setOnPreparedListener { mediaPlayer ->
                        playbackError = null
                        mediaPlayer.setOnCompletionListener { isPlaying = false }
                    }
                    setOnCompletionListener { isPlaying = false }
                    setOnErrorListener { _, _, _ ->
                        isPlaying = false
                        playbackError = "Não foi possível reproduzir esta mídia neste aparelho."
                        true
                    }
                    videoView = this
                }
            },
            update = { view ->
                videoView = view
                if (view.tag != playback.url) {
                    view.stopPlayback()
                    view.tag = playback.url
                    playbackError = null
                    isPlaying = false
                    view.bindProtectedMedia(playback)
                }
            },
            modifier = if (isAudio) Modifier.size(1.dp) else Modifier.fillMaxWidth().heightIn(max = 360.dp),
        )
        playbackError?.let { Text(it, color = Pwa.Primary) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                videoView?.let { view ->
                    if (view.isPlaying) { view.pause(); isPlaying = false }
                    else { playbackError = null; view.start(); isPlaying = true }
                }
            }) { Text(if (isPlaying) "Pausar" else if (isAudio) "Ouvir" else "Reproduzir") }
            Text(if (isAudio) "Áudio protegido" else "Vídeo protegido")
        }
    }
}
