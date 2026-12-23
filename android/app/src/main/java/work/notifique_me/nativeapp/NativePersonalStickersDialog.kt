package work.notifique_me.nativeapp

import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState

@Composable
internal fun NativePersonalStickersDialog(
    state: NativeStickersUiState,
    onRefresh: () -> Unit,
    onLoadBytes: (String) -> Unit,
    onSelectSticker: (NativePersonalSticker) -> Unit,
    onRenameSticker: (Long, String) -> Unit,
    onDeleteSticker: (Long) -> Unit,
    onCreateFromPhoto: (NativeComposerImage) -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("todas") }
    var renaming by remember { mutableStateOf<NativePersonalSticker?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<NativePersonalSticker?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?.takeIf { it.isNotBlank() } ?: "figurinha"
                    val mime = resolveUploadMime(context, uri, name)
                        ?.takeIf { it.startsWith("image/") }
                        ?: error("Selecione uma imagem válida (PNG/JPG/WebP).")
                    val bytes = readUriBounded(context, uri, 20 * 1024 * 1024)
                    if (bytes.isEmpty()) error("A imagem selecionada está vazia.")
                    NativeComposerImage(
                        initialBytes = bytes,
                        originalBytes = bytes,
                        filename = name,
                        mimeType = mime,
                    )
                }
            }
            loaded.onSuccess { img ->
                onDismiss()
                onCreateFromPhoto(img)
            }.onFailure { err ->
                onError(err.message ?: "Não foi possível abrir a imagem selecionada.")
            }
        }
    }

    val categories = remember(state.stickers) {
        val cats = state.stickers.map { it.category.trim() }.filter { it.isNotBlank() }.distinct().sorted()
        listOf("todas") + cats
    }

    val filtered = remember(state.stickers, search, selectedCategory) {
        val q = search.trim().lowercase()
        state.stickers.filter { sticker ->
            val catOk = selectedCategory == "todas" || sticker.category.equals(selectedCategory, ignoreCase = true)
            val searchOk = q.isEmpty() ||
                sticker.name.lowercase().contains(q) ||
                sticker.category.lowercase().contains(q)
            catOk && searchOk
        }
    }

    LaunchedEffect(state.stickers) {
        state.stickers.forEach { s ->
            if (!state.bytesByFileKey.containsKey(s.fileKey)) {
                onLoadBytes(s.fileKey)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(min = 320.dp, max = 660.dp)
                .testTag("personal-stickers-dialog"),
            shape = RoundedCornerShape(18.dp),
            color = Pwa.Card,
            contentColor = Pwa.Foreground,
            border = BorderStroke(1.dp, Pwa.Border),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = Pwa.Primary, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Minhas figurinhas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "${state.stickers.size} salva(s) • Toque para anexar",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pwa.MutedForeground,
                            )
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !state.loading && !state.busy) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar figurinhas", tint = Pwa.Foreground)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Fechar", tint = Pwa.Foreground)
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Buscar figurinha...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag("personal-stickers-create-btn"),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Criar figurinha da galeria")
                }

                if (categories.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        categories.forEach { cat ->
                            val active = cat.equals(selectedCategory, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (active) Pwa.Primary else Pwa.Background,
                                border = BorderStroke(1.dp, if (active) Pwa.Primary else Pwa.Border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { selectedCategory = cat },
                            ) {
                                Text(
                                    text = if (cat == "todas") "Todas" else cat,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) Color.White else Pwa.Foreground,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                state.error?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                state.statusMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = Pwa.Primary)
                }

                Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 160.dp, max = 380.dp)) {
                    when {
                        state.loading && state.stickers.isEmpty() -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Pwa.Primary)
                            }
                        }
                        filtered.isEmpty() -> {
                            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (state.stickers.isEmpty()) {
                                        "Você ainda não tem figurinhas salvas.\nToque em \"Criar figurinha da galeria\" para começar."
                                    } else {
                                        "Nenhuma figurinha encontrada para o filtro atual."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Pwa.MutedForeground,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                items(filtered, key = { it.id }) { sticker ->
                                    val bytes = state.bytesByFileKey[sticker.fileKey]
                                    val bitmap = remember(sticker.fileKey, bytes) {
                                        bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Pwa.Background,
                                        border = BorderStroke(1.dp, Pwa.Border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("personal-sticker-item-${sticker.id}"),
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(74.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable(enabled = !state.busy) {
                                                        onSelectSticker(sticker)
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                ComposerImageCheckerboard(Modifier.fillMaxSize()) {
                                                    if (bitmap != null) {
                                                        Image(
                                                            bitmap = bitmap.asImageBitmap(),
                                                            contentDescription = sticker.name,
                                                            contentScale = ContentScale.Fit,
                                                            modifier = Modifier.fillMaxSize().padding(4.dp),
                                                        )
                                                    } else {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(18.dp),
                                                            strokeWidth = 2.dp,
                                                            color = Pwa.Primary,
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                sticker.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Pwa.Foreground,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        renaming = sticker
                                                        renameDraft = sticker.name
                                                    },
                                                    modifier = Modifier.size(26.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Edit,
                                                        contentDescription = "Renomear ${sticker.name}",
                                                        tint = Pwa.MutedForeground,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { deleting = sticker },
                                                    modifier = Modifier.size(26.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.DeleteOutline,
                                                        contentDescription = "Remover ${sticker.name}",
                                                        tint = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = onDismiss) { Text("Fechar") }
                }
            }
        }
    }

    renaming?.let { target ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renomear figurinha") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(80) },
                    singleLine = true,
                    label = { Text("Nome") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameDraft.trim().isNotEmpty(),
                    onClick = {
                        onRenameSticker(target.id, renameDraft.trim())
                        renaming = null
                    },
                ) { Text("Salvar") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("Cancelar") }
            },
        )
    }

    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Excluir figurinha") },
            text = { Text("Remover \"${target.name}\" da sua coleção pessoal?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSticker(target.id)
                    deleting = null
                }) { Text("Excluir") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancelar") }
            },
        )
    }
}
