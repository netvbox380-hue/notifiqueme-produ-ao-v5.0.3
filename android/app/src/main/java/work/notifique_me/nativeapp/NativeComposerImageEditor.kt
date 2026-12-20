package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Button
import androidx.compose.material3.Dialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal fun makeImageThumbnailBytes(bytes: ByteArray, maxSide: Int): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide * 2) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
    val thumbnail = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
    ByteArrayOutputStream().use { out ->
        thumbnail.compress(Bitmap.CompressFormat.JPEG, 84, out)
        if (thumbnail !== bitmap) thumbnail.recycle()
        bitmap.recycle()
        out.toByteArray()
    }
}.getOrNull()

@Composable
internal fun ComposerImageCheckerboard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { content() }
}

internal data class NativeComposerImage(
    val initialBytes: ByteArray? = null,
    val originalBytes: ByteArray? = null,
    val filename: String? = null,
    val mimeType: String? = null,
    val editingAttachmentFileId: Long? = null,
)

private fun decodeImage(bytes: ByteArray): Bitmap =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Não foi possível abrir esta imagem.")

private fun rotateImage(source: Bitmap): Bitmap =
    Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(90f) }, true)

private fun cropImageToSquare(source: Bitmap): Bitmap {
    val side = minOf(source.width, source.height)
    val left = (source.width - side) / 2
    val top = (source.height - side) / 2
    return Bitmap.createBitmap(source, left, top, side, side)
}

private fun encodePng(bitmap: Bitmap, overlay: String): ByteArray {
    val output = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    if (overlay.isNotBlank()) {
        Canvas(output).drawText(
            overlay,
            output.width * 0.05f,
            output.height * 0.92f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.WHITE
                textSize = (output.width * 0.075f).coerceIn(22f, 96f)
                setShadowLayer(5f, 1f, 2f, AndroidColor.BLACK)
            },
        )
    }
    return ByteArrayOutputStream().use { stream ->
        output.compress(Bitmap.CompressFormat.PNG, 100, stream)
        output.recycle()
        stream.toByteArray()
    }
}

@Composable
internal fun NativeComposerImageEditor(
    input: NativeComposerImage,
    onConfirm: (String, String, ByteArray, Long?, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val original = input.initialBytes ?: input.originalBytes ?: return
    var editedBytes by remember(input) { mutableStateOf(original) }
    var bitmap by remember(input) { mutableStateOf(runCatching { decodeImage(original) }.getOrNull()) }
    var text by remember(input) { mutableStateOf("") }
    var error by remember(input) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(input.filename ?: "Pré-visualizar imagem", color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                TextButton(onClick = onDismiss) { Text("Fechar", color = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                bitmap?.let { current ->
                    Image(
                        bitmap = current.asImageBitmap(),
                        contentDescription = "Pré-visualização da imagem",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().testTag("composer-image-editor-preview"),
                    )
                    if (text.isNotBlank()) {
                        Text(text, color = Color.White, style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp))
                    }
                } ?: Text(error ?: "Não foi possível abrir esta imagem.", color = Color.White)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            runCatching { withContext(Dispatchers.Default) { rotateImage(decodeImage(editedBytes)) } }
                                .onSuccess { next -> bitmap = next; editedBytes = encodePng(next, "") }
                                .onFailure { error = "Falha ao girar a imagem." }
                        }
                    }, modifier = Modifier.weight(1f).testTag("composer-image-rotate"),
                ) { Text("Girar") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            runCatching { withContext(Dispatchers.Default) { cropImageToSquare(decodeImage(editedBytes)) } }
                                .onSuccess { next -> bitmap = next; editedBytes = encodePng(next, "") }
                                .onFailure { error = "Falha ao recortar a imagem." }
                        }
                    }, modifier = Modifier.weight(1f).testTag("composer-image-crop"),
                ) { Text("Recortar") }
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it }, label = { Text("Texto na imagem") },
                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("composer-image-text"),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onConfirm(input.filename ?: "imagem", input.mimeType ?: "image/jpeg", original, input.editingAttachmentFileId, false)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp).testTag("composer-image-use-original"),
                ) { Text("Original") }
                Button(
                    onClick = {
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.Default) {
                                    val base = decodeImage(editedBytes)
                                    encodePng(base, text)
                                }
                            }.onSuccess { bytes ->
                                val name = (input.filename ?: "imagem").substringBeforeLast('.') + ".png"
                                onConfirm(name, "image/png", bytes, input.editingAttachmentFileId, true)
                                onDismiss()
                            }.onFailure { error = "Não foi possível preparar a imagem editada." }
                        }
                    }, modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp).testTag("composer-image-confirm"),
                ) { Text("Usar imagem") }
            }
        }
    }
}
