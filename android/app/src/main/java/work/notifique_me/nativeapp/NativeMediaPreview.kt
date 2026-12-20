package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import work.notifique_me.nativeapp.api.NativeMediaClient
import work.notifique_me.nativeapp.api.NativeMediaPlayback
import kotlin.math.abs

/** Pure geometry helpers for WhatsApp-style pinch-to-zoom, pan clamping, and double-tap zoom. */
internal object ZoomViewportMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f

    fun clampScale(scale: Float, minScale: Float = MIN_SCALE, maxScale: Float = MAX_SCALE): Float =
        scale.coerceIn(minScale, maxScale)

    fun clampOffset(offset: Offset, scale: Float, containerSize: IntSize): Offset {
        if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) return Offset.Zero
        val maxX = ((containerSize.width * (scale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerSize.height * (scale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(
            x = offset.x.coerceIn(-maxX, maxX),
            y = offset.y.coerceIn(-maxY, maxY),
        )
    }

    fun applyPinchTransform(
        currentScale: Float,
        currentOffset: Offset,
        centroid: Offset,
        panChange: Offset,
        zoomChange: Float,
        containerSize: IntSize,
    ): Pair<Float, Offset> {
        val nextScale = clampScale(currentScale * zoomChange)
        if (nextScale <= 1.001f) return MIN_SCALE to Offset.Zero
        val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
        val effectiveZoom = if (currentScale > 0f) nextScale / currentScale else 1f
        val focalShift = (centroid - center - currentOffset) * (1f - effectiveZoom)
        val rawOffset = currentOffset + panChange + focalShift
        return nextScale to clampOffset(rawOffset, nextScale, containerSize)
    }

    fun doubleTapTarget(
        tapPosition: Offset,
        currentScale: Float,
        containerSize: IntSize,
        zoomedScale: Float = DOUBLE_TAP_SCALE,
    ): Pair<Float, Offset> {
        if (currentScale > 1.05f) return MIN_SCALE to Offset.Zero
        val targetScale = clampScale(zoomedScale)
        val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
        val desiredOffset = (center - tapPosition) * (targetScale - 1f)
        return targetScale to clampOffset(desiredOffset, targetScale, containerSize)
    }
}

@Composable
internal fun NativeImagePreview(bytes: ByteArray, title: String) {
    val context = LocalContext.current
    val request = remember(bytes) {
        ImageRequest.Builder(context)
            .data(bytes)
            .size(Size.ORIGINAL)
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = title,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .testTag("native-image-preview"),
    )
}

/**
 * Fullscreen immersive image viewer supporting:
 * - Pinch-to-zoom (1x to 5x)
 * - Pan / drag when zoomed in
 * - Double-tap to zoom around focal point and reset back to 1x
 * - Vertical swipe-down to dismiss when at 1x
 * - Full resolution + EXIF orientation preservation via Coil Size.ORIGINAL
 * - Loading, error and retry states
 */
@Composable
internal fun NativeFullscreenImageDialog(
    title: String,
    subtitle: String? = null,
    imageModel: Any?,
    isLoading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    imageTestTag: String = "native-image-preview",
    loadingTestTag: String = "native-image-loading",
    errorTestTag: String = "native-image-error",
    extraActions: (@Composable () -> Unit)? = null,
    bottomActions: (@Composable () -> Unit)? = null,
) {
    var scale by remember(imageModel) { mutableFloatStateOf(1f) }
    var offset by remember(imageModel) { mutableStateOf(Offset.Zero) }
    var dismissDragY by remember(imageModel) { mutableFloatStateOf(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var loadError by remember(imageModel) { mutableStateOf<String?>(null) }
    var decodingImage by remember(imageModel) { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 130.dp.toPx() }
    val scope = rememberCoroutineScope()
    val scaleAnim = remember(imageModel) { Animatable(1f) }

    fun resetZoom() {
        scale = 1f
        offset = Offset.Zero
        dismissDragY = 0f
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        val backdropAlpha = (1f - (abs(dismissDragY) / (dismissThresholdPx * 2.5f))).coerceIn(0.45f, 1f)
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("fullscreen-image-viewer"),
            color = Color.Black.copy(alpha = backdropAlpha),
            contentColor = Color.White,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    isLoading -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.testTag(loadingTestTag),
                        )
                        Text("Carregando imagem…", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    error != null || loadError != null -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            error ?: loadError ?: "Imagem indisponível.",
                            color = Pwa.Primary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag(errorTestTag),
                        )
                        onRetry?.let { retry ->
                            OutlinedButton(onClick = retry) {
                                Text("Tentar novamente", color = Color.White)
                            }
                        }
                    }
                    imageModel != null -> {
                        val context = LocalContext.current
                        val request = remember(imageModel) {
                            ImageRequest.Builder(context)
                                .data(imageModel)
                                .size(Size.ORIGINAL)
                                .crossfade(false)
                                .build()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { containerSize = it }
                                .pointerInput(imageModel) {
                                    detectTapGestures(
                                        onDoubleTap = { tapPos ->
                                            val (targetScale, targetOffset) = ZoomViewportMath.doubleTapTarget(
                                                tapPosition = tapPos,
                                                currentScale = scale,
                                                containerSize = containerSize,
                                            )
                                            val startScale = scale
                                            val startOffset = offset
                                            scope.launch {
                                                scaleAnim.snapTo(0f)
                                                scaleAnim.animateTo(1f, animationSpec = tween(220)) {
                                                    val t = value
                                                    scale = startScale + (targetScale - startScale) * t
                                                    offset = Offset(
                                                        startOffset.x + (targetOffset.x - startOffset.x) * t,
                                                        startOffset.y + (targetOffset.y - startOffset.y) * t,
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                                .pointerInput(imageModel) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        var zoomingOrPanning = false
                                        var draggingToDismiss = false
                                        do {
                                            val event = awaitPointerEvent()
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2) {
                                                val zoomChange = event.calculateZoom()
                                                val panChange = event.calculatePan()
                                                val centroid = event.calculateCentroid(useCurrent = true)
                                                val centroidSize = event.calculateCentroidSize(useCurrent = true)
                                                if (zoomChange != 1f || panChange != Offset.Zero || centroidSize > 0f) {
                                                    zoomingOrPanning = true
                                                    draggingToDismiss = false
                                                    dismissDragY = 0f
                                                    val (nextScale, nextOffset) = ZoomViewportMath.applyPinchTransform(
                                                        currentScale = scale,
                                                        currentOffset = offset,
                                                        centroid = centroid,
                                                        panChange = panChange,
                                                        zoomChange = zoomChange,
                                                        containerSize = containerSize,
                                                    )
                                                    scale = nextScale
                                                    offset = nextOffset
                                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                                }
                                            } else if (pressedCount == 1) {
                                                val panChange = event.calculatePan()
                                                if (scale > 1.02f) {
                                                    if (panChange != Offset.Zero) {
                                                        zoomingOrPanning = true
                                                        offset = ZoomViewportMath.clampOffset(
                                                            offset + panChange,
                                                            scale,
                                                            containerSize,
                                                        )
                                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                                    }
                                                } else if (!zoomingOrPanning && panChange != Offset.Zero) {
                                                    if (draggingToDismiss || (panChange.y > 4f && abs(panChange.y) > abs(panChange.x))) {
                                                        draggingToDismiss = true
                                                        dismissDragY = (dismissDragY + panChange.y).coerceAtLeast(0f)
                                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                                    }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })

                                        if (draggingToDismiss) {
                                            if (dismissDragY >= dismissThresholdPx) {
                                                dismissDragY = 0f
                                                onDismiss()
                                            } else {
                                                dismissDragY = 0f
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = request,
                                contentDescription = title,
                                contentScale = ContentScale.Fit,
                                onLoading = { decodingImage = true; loadError = null },
                                onSuccess = { decodingImage = false; loadError = null },
                                onError = { decodingImage = false; loadError = "Não foi possível exibir esta imagem." },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offset.x
                                        translationY = offset.y + dismissDragY
                                    }
                                    .testTag(imageTestTag),
                            )
                            if (decodingImage) {
                                CircularProgressIndicator(color = Color.White)
                            }
                        }
                    }
                    else -> Text(
                        "Imagem indisponível.",
                        color = Color.LightGray,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                // Top overlay bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.62f))
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        subtitle?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.LightGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (scale > 1.05f) {
                        TextButton(
                            onClick = { resetZoom() },
                            modifier = Modifier.testTag("fullscreen-image-reset-zoom"),
                        ) {
                            Text("${String.format(java.util.Locale.US, "%.1fx", scale)} • 1x", color = Color.White)
                        }
                    }
                    extraActions?.invoke()
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("fullscreen-image-close"),
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Fechar",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(4.dp))
                        Text("Fechar", color = Color.White)
                    }
                }

                bottomActions?.let { actions ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.72f))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actions()
                    }
                }

                if (bottomActions == null && !isLoading && error == null && loadError == null && imageModel != null && scale <= 1.05f) {
                    Text(
                        text = "Use pinça ou toque duplo para ampliar • Arraste para baixo para fechar",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp, start = 16.dp, end = 16.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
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
internal fun NativeMediaPlayer(
    playback: NativeMediaPlayback,
    isAudio: Boolean,
    autoPlay: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var videoView by remember(playback.url, playback.headers) { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember(playback.url, playback.headers) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(playback.url) { mutableStateOf(false) }
    var isBuffering by remember(playback.url) { mutableStateOf(true) }
    var isPlaying by remember(playback.url) { mutableStateOf(false) }
    var isCompleted by remember(playback.url) { mutableStateOf(false) }
    var isMuted by remember(playback.url) { mutableStateOf(false) }
    var durationMs by remember(playback.url) { mutableLongStateOf(0L) }
    var positionMs by remember(playback.url) { mutableLongStateOf(0L) }
    var videoRatio by remember(playback.url) { mutableFloatStateOf(16f / 9f) }
    var playbackError by remember(playback.url) { mutableStateOf<String?>(null) }
    var retryNonce by remember(playback.url) { mutableIntStateOf(0) }

    DisposableEffect(playback.url, retryNonce) {
        onDispose {
            runCatching { videoView?.stopPlayback() }
            mediaPlayerRef = null
            videoView = null
        }
    }

    LaunchedEffect(playback.url, isPrepared, isPlaying, retryNonce) {
        while (isActive && isPrepared) {
            val v = videoView
            if (v != null) {
                runCatching {
                    val dur = v.duration.toLong()
                    if (dur > 0L) durationMs = dur
                    val pos = v.currentPosition.toLong()
                    if (pos >= 0L) positionMs = pos
                    isPlaying = v.isPlaying
                }
            }
            delay(250)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isAudio) {
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        tag = "${playback.url}#$retryNonce"
                        bindProtectedMedia(playback)
                        setOnPreparedListener { mp ->
                            mediaPlayerRef = mp
                            isPrepared = true
                            isBuffering = false
                            playbackError = null
                            durationMs = mp.duration.toLong().coerceAtLeast(0L)
                            mp.setOnCompletionListener {
                                isPlaying = false
                                isCompleted = true
                                positionMs = durationMs
                            }
                            if (autoPlay) {
                                start()
                                isPlaying = true
                            }
                        }
                        setOnErrorListener { _, _, _ ->
                            isPlaying = false
                            isBuffering = false
                            playbackError = "Não foi possível reproduzir este áudio neste aparelho."
                            true
                        }
                        videoView = this
                    }
                },
                update = { view ->
                    videoView = view
                    val key = "${playback.url}#$retryNonce"
                    if (view.tag != key) {
                        view.stopPlayback()
                        view.tag = key
                        isPrepared = false
                        isBuffering = true
                        playbackError = null
                        isPlaying = false
                        isCompleted = false
                        view.bindProtectedMedia(playback)
                    }
                },
                modifier = Modifier.size(1.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 200.dp, max = 460.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    factory = { context ->
                        VideoView(context).apply {
                            tag = "${playback.url}#$retryNonce"
                            bindProtectedMedia(playback)
                            setOnPreparedListener { mp ->
                                mediaPlayerRef = mp
                                isPrepared = true
                                isBuffering = false
                                playbackError = null
                                isCompleted = false
                                if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                    videoRatio = (mp.videoWidth.toFloat() / mp.videoHeight.toFloat()).coerceIn(0.45f, 2.4f)
                                }
                                durationMs = mp.duration.toLong().coerceAtLeast(0L)
                                mp.setVolume(if (isMuted) 0f else 1f, if (isMuted) 0f else 1f)
                                mp.setOnVideoSizeChangedListener { _, width, height ->
                                    if (width > 0 && height > 0) {
                                        videoRatio = (width.toFloat() / height.toFloat()).coerceIn(0.45f, 2.4f)
                                    }
                                }
                                mp.setOnInfoListener { _, what, _ ->
                                    when (what) {
                                        MediaPlayer.MEDIA_INFO_BUFFERING_START -> isBuffering = true
                                        MediaPlayer.MEDIA_INFO_BUFFERING_END,
                                        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START,
                                        -> isBuffering = false
                                    }
                                    false
                                }
                                mp.setOnCompletionListener {
                                    isPlaying = false
                                    isCompleted = true
                                    positionMs = durationMs
                                }
                                if (autoPlay) {
                                    start()
                                    isPlaying = true
                                } else {
                                    // Seek to 1ms so first frame paints cleanly instead of blank black.
                                    runCatching { seekTo(1) }
                                }
                            }
                            setOnCompletionListener {
                                isPlaying = false
                                isCompleted = true
                                positionMs = durationMs
                            }
                            setOnErrorListener { _, _, _ ->
                                isPlaying = false
                                isBuffering = false
                                playbackError = "Não foi possível reproduzir este vídeo neste aparelho (formato ou conexão indisponível)."
                                true
                            }
                            videoView = this
                        }
                    },
                    update = { view ->
                        videoView = view
                        val key = "${playback.url}#$retryNonce"
                        if (view.tag != key) {
                            view.stopPlayback()
                            view.tag = key
                            isPrepared = false
                            isBuffering = true
                            playbackError = null
                            isPlaying = false
                            isCompleted = false
                            view.bindProtectedMedia(playback)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(videoRatio)
                        .testTag("native-video-surface"),
                )

                if (isBuffering && playbackError == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Text("Carregando vídeo…", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        playbackError?.let { errMsg ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(errMsg, color = Pwa.Primary, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    playbackError = null
                    isBuffering = true
                    retryNonce++
                    onRetry?.invoke()
                }) {
                    Text("Tentar novamente")
                }
            }
        }

        if (durationMs > 0L) {
            val safePos = positionMs.coerceIn(0L, durationMs)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Slider(
                    value = safePos.toFloat(),
                    onValueChange = { target ->
                        positionMs = target.toLong()
                        runCatching { videoView?.seekTo(target.toInt()) }
                    },
                    valueRange = 0f..durationMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Pwa.Primary,
                        activeTrackColor = Pwa.Primary,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("native-media-seekbar"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        NativeVideoThumbnails.formatDuration(safePos) ?: "0:00",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.LightGray,
                    )
                    Text(
                        NativeVideoThumbnails.formatDuration(durationMs) ?: "0:00",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.LightGray,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    videoView?.let { view ->
                        if (view.isPlaying) {
                            view.pause()
                            isPlaying = false
                        } else {
                            playbackError = null
                            if (isCompleted) {
                                runCatching { view.seekTo(0) }
                                isCompleted = false
                            }
                            view.start()
                            isPlaying = true
                        }
                    }
                },
                enabled = playbackError == null,
                modifier = Modifier.testTag("native-media-play-toggle"),
            ) {
                Icon(
                    imageVector = when {
                        isPlaying -> Icons.Outlined.Pause
                        isCompleted -> Icons.Outlined.Replay
                        else -> Icons.Outlined.PlayArrow
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(4.dp))
                Text(
                    when {
                        isPlaying -> "Pausar"
                        isCompleted -> "Repetir"
                        isAudio -> "Ouvir"
                        else -> "Reproduzir"
                    },
                )
            }
            IconButton(
                onClick = {
                    isMuted = !isMuted
                    val vol = if (isMuted) 0f else 1f
                    runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                },
                modifier = Modifier.testTag("native-media-mute-toggle"),
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                    contentDescription = if (isMuted) "Ativar som" else "Silenciar",
                    tint = Color.White,
                )
            }
            Text(
                text = if (isAudio) "Áudio protegido" else "Vídeo protegido",
                style = MaterialTheme.typography.labelSmall,
                color = Color.LightGray,
            )
        }
    }
}

/** Fullscreen video/audio viewer modal with loading, error retry, duration, seekbar and controls. */
@Composable
internal fun NativeFullscreenMediaDialog(
    title: String,
    playback: NativeMediaPlayback?,
    isAudio: Boolean,
    isLoading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    loadingTestTag: String = "inbox-media-loading",
    errorTestTag: String = "native-media-error",
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().testTag("fullscreen-media-player"),
            color = Color.Black,
            contentColor = Color.White,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("fullscreen-media-close")) {
                        Icon(Icons.Outlined.Close, contentDescription = "Fechar", tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Fechar", color = Color.White)
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        error != null -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(error, color = Pwa.Primary, modifier = Modifier.testTag(errorTestTag))
                            onRetry?.let { retry ->
                                OutlinedButton(onClick = retry) { Text("Tentar novamente", color = Color.White) }
                            }
                        }
                        isLoading || playback == null -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.testTag(loadingTestTag))
                            Text(
                                if (isAudio) "Carregando áudio…" else "Preparando vídeo…",
                                color = Color.LightGray,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        else -> NativeMediaPlayer(
                            playback = playback,
                            isAudio = isAudio,
                            autoPlay = true,
                            onRetry = onRetry,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Inline real image thumbnail loaded securely via /api/media.
 * Tapping immediately opens the fullscreen pinch-to-zoom viewer.
 */
@Composable
internal fun NativeInlineProtectedImagePreview(
    fileKey: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var bitmap by remember(fileKey) { mutableStateOf(NativeAuthenticatedMediaCache.cachedImageThumbnail(fileKey)) }
    var loading by remember(fileKey) { mutableStateOf(false) }

    LaunchedEffect(fileKey) {
        if (bitmap?.takeUnless { it.isRecycled } != null) return@LaunchedEffect
        if (BuildConfig.API_ORIGIN.isBlank() || !NativeMediaClient.isLikelyImagePreviewKey(fileKey)) {
            loading = false
            return@LaunchedEffect
        }
        if (!NativeAuthenticatedMediaCache.hasActiveSession(context)) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        try {
            bitmap = withTimeoutOrNull(18_000L) {
                NativeAuthenticatedMediaCache.loadImageThumbnail(context, fileKey)
            }
        } finally {
            loading = false
        }
    }

    val loaded = bitmap?.takeUnless { it.isRecycled }
    if (loaded == null) {
        if (!loading) return
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0E1420))
                .border(1.dp, Pwa.Border, RoundedCornerShape(10.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Text("Carregando imagem…", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
            }
        }
        return
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp, max = 240.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E1420))
            .border(1.dp, Pwa.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Outlined.ZoomIn, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            Text("Ampliar", color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * Inline real video thumbnail extracted from the authenticated /api/media stream via MediaMetadataRetriever
 * (with local bounded cache fallback for OEM devices). Shows the actual video frame with Play badge + real
 * duration pill; never uses a fake/stock image.
 */
@Composable
internal fun NativeInlineProtectedVideoPreview(
    fileKey: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var preview by remember(fileKey) { mutableStateOf(NativeAuthenticatedMediaCache.cachedVideoThumbnail(fileKey)) }
    var loading by remember(fileKey) { mutableStateOf(false) }

    LaunchedEffect(fileKey) {
        if (preview?.takeUnless { it.bitmap.isRecycled } != null) return@LaunchedEffect
        if (BuildConfig.API_ORIGIN.isBlank()) {
            loading = false
            return@LaunchedEffect
        }
        if (!NativeAuthenticatedMediaCache.hasActiveSession(context)) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        try {
            preview = withTimeoutOrNull(25_000L) {
                NativeAuthenticatedMediaCache.loadVideoThumbnail(context, fileKey)
            }
        } finally {
            loading = false
        }
    }

    val loaded = preview?.takeUnless { it.bitmap.isRecycled }
    if (loaded == null) {
        if (!loading) return
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(160.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black)
                .border(1.dp, Pwa.Border, RoundedCornerShape(10.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Text("Carregando prévia do vídeo…", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
            }
        }
        return
    }
    val durationLabel = remember(loaded.durationMs) { NativeVideoThumbnails.formatDuration(loaded.durationMs) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 140.dp, max = 230.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .border(1.dp, Pwa.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = loaded.bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(200.dp),
        )
        Box(
            modifier = Modifier
                .size(54.dp)
                .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.PlayArrow,
                contentDescription = "Reproduzir vídeo",
                tint = Color.White,
                modifier = Modifier.size(32.dp),
            )
        }
        durationLabel?.let { label ->
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
