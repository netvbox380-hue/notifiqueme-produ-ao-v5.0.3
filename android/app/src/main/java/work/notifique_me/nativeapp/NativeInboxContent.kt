@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import work.notifique_me.nativeapp.auth.NativeInboxItem
import work.notifique_me.nativeapp.auth.NATIVE_LEGACY_FEEDBACK_OPTIONS
import work.notifique_me.nativeapp.auth.NativeInboxUiState
import work.notifique_me.nativeapp.auth.NativePersonalAnnouncement
import work.notifique_me.nativeapp.api.NativeMediaClient
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
internal fun NativeInboxContent(
    state: NativeInboxUiState,
    onRefresh: () -> Unit,
    onMarkRead: (Long) -> Unit,
    onLoadMore: () -> Unit,
    onCreateReferral: () -> Unit = {},
    onReferralConsumed: () -> Unit = {},
    onMarkAllRead: () -> Unit = {},
    onClearAll: () -> Unit = {},
    onLogout: () -> Unit = {},
    onSetFeedback: (Long, String) -> Unit = { _, _ -> },
    onLoadImagePreview: (Long) -> Unit = {},
    onLoadAttachments: (Long) -> Unit = {},
    onCloseAttachments: () -> Unit = {},
    onLoadAttachmentPreview: (Long, String, String) -> Unit = { _, _, _ -> },
    onCloseImagePreview: () -> Unit = {},
    onPlayMedia: (Long, String, String) -> Unit = { _, _, _ -> },
    onRetryMedia: () -> Unit = {},
    onCloseMedia: () -> Unit = {},
    focusDeliveryId: Long? = null,
    onFocusDeliveryConsumed: () -> Unit = {},
    modifier: Modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
    headerContent: (@Composable () -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val loaded = state as? NativeInboxUiState.Loaded
    val allItems = loaded?.items.orEmpty()
    var filter by remember { mutableStateOf("unread") }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var externalZoomImage by remember { mutableStateOf<Pair<String, String>?>(null) }
    val listState = rememberLazyListState()

    // Mirror the PWA's stable unread snapshot: reading a message changes its
    // visual state without removing it from this tab session.
    var stableUnreadIds by remember {
        mutableStateOf<Set<Long>>(allItems.filterNot { it.isRead }.mapTo(linkedSetOf()) { it.deliveryId })
    }
    LaunchedEffect(allItems) {
        val currentIds = allItems.mapTo(hashSetOf()) { it.deliveryId }
        val retainedIds = stableUnreadIds.filterTo(linkedSetOf()) { it in currentIds }
        val newlyUnreadIds = allItems.filterNot { it.isRead }.mapTo(linkedSetOf()) { it.deliveryId }
        stableUnreadIds = retainedIds + newlyUnreadIds
    }
    val visibleItems = if (filter == "all") allItems
        else allItems.filter { it.deliveryId in stableUnreadIds }
    LaunchedEffect(focusDeliveryId, allItems, filter) {
        val targetId = focusDeliveryId ?: return@LaunchedEffect
        if (allItems.isEmpty()) return@LaunchedEffect
        val existsInAll = allItems.any { it.deliveryId == targetId }
        if (!existsInAll) return@LaunchedEffect
        if (filter != "all" && visibleItems.none { it.deliveryId == targetId }) {
            filter = "all"
            return@LaunchedEffect
        }
        val targetIndex = visibleItems.indexOfFirst { it.deliveryId == targetId }
        if (targetIndex >= 0) {
            // Offset for optional header, toolbar, optional announcement and branding items.
            val headerOffset = (if (headerContent != null) 1 else 0) + 1 +
                (if (loaded?.announcement != null || loaded?.announcementError != null) 1 else 0) +
                (if (loaded?.branding != null || loaded?.brandingError != null) 1 else 0)
            runCatching { listState.animateScrollToItem(headerOffset + targetIndex) }
            onFocusDeliveryConsumed()
        }
    }
    var pendingReadIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var attemptedAutoReadIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    LaunchedEffect(allItems, loaded?.error, loaded != null) {
        val existingIds = allItems.mapTo(hashSetOf()) { it.deliveryId }
        val readIds = allItems.filter { it.isRead }.mapTo(hashSetOf()) { it.deliveryId }
        pendingReadIds = if (loaded == null || loaded.error != null) {
            emptySet()
        } else {
            (pendingReadIds intersect existingIds) - readIds
        }
        if (loaded == null) attemptedAutoReadIds = emptySet()
    }
    val latestOnMarkRead by rememberUpdatedState(onMarkRead)
    val dispatchMarkRead: (Long) -> Unit = { id ->
        if (id > 0 && id !in pendingReadIds && visibleItems.any { it.deliveryId == id && !it.isRead }) {
            pendingReadIds = pendingReadIds + id
            attemptedAutoReadIds = attemptedAutoReadIds + id
            onMarkRead(id)
        }
    }
    val unreadVisibleIds by rememberUpdatedState(
        visibleItems.filterNot { it.isRead }.mapTo(hashSetOf()) { it.deliveryId },
    )

    // Match the PWA's visibility rule: >=60% visible for 700 ms.
    LaunchedEffect(loaded != null, listState) {
        if (loaded == null) return@LaunchedEffect
        coroutineScope {
            val visibilityTimers = mutableMapOf<Long, Job>()
            try {
                snapshotFlow {
                    val unreadIds = unreadVisibleIds
                    val pendingIds = pendingReadIds
                    val attemptedIds = attemptedAutoReadIds
                    val info = listState.layoutInfo
                    val thresholdVisibleIds = info.visibleItemsInfo.mapNotNull { row ->
                        val id = row.key as? Long ?: return@mapNotNull null
                        if (row.size <= 0) return@mapNotNull null
                        val visible = (minOf(row.offset + row.size, info.viewportEndOffset) -
                            maxOf(row.offset, info.viewportStartOffset)).coerceAtLeast(0)
                        if (visible.toFloat() / row.size >= 0.6f) id else null
                    }
                    val eligibleIds = thresholdVisibleIds.filter { id ->
                        id in unreadIds && id !in pendingIds && id !in attemptedIds
                    }
                    thresholdVisibleIds to eligibleIds
                }.distinctUntilChanged().collect { eligibleIds ->
                    val thresholdVisibleIds = eligibleIds.first
                    val visibleSet = thresholdVisibleIds.toSet()
                    val eligibleSet = eligibleIds.second.toSet()
                    val retainedAttempts = attemptedAutoReadIds.intersect(visibleSet).intersect(unreadVisibleIds)
                    if (retainedAttempts != attemptedAutoReadIds) attemptedAutoReadIds = retainedAttempts
                    (visibilityTimers.keys - eligibleSet).forEach { id ->
                        visibilityTimers.remove(id)?.cancel()
                    }
                    eligibleIds.second.forEach { id ->
                        if (id !in visibilityTimers) {
                            visibilityTimers[id] = launch {
                                delay(700)
                                val info = listState.layoutInfo
                                val row = info.visibleItemsInfo.firstOrNull { it.key == id }
                                val stillVisible = row != null && row.size > 0 &&
                                    (minOf(row.offset + row.size, info.viewportEndOffset) -
                                        maxOf(row.offset, info.viewportStartOffset)).coerceAtLeast(0).toFloat() / row.size >= 0.6f
                                if (stillVisible && id in unreadVisibleIds && id !in pendingReadIds && id !in attemptedAutoReadIds) {
                                    attemptedAutoReadIds = attemptedAutoReadIds + id
                                    pendingReadIds = pendingReadIds + id
                                    latestOnMarkRead(id)
                                }
                                visibilityTimers.remove(id)
                            }
                        }
                    }
                }
            } finally {
                visibilityTimers.values.forEach { it.cancel() }
                visibilityTimers.clear()
            }
        }
    }

    val invite = loaded?.referralInvite
    LaunchedEffect(invite) {
        if (invite != null) {
            val shareText = "Indique e Ganhe 🎁\n\nCrie seu acesso pelo meu convite:\n" +
                invite.inviteUrl + "\n\nFunciona em Android e iPhone/iPad.\n" +
                "Android: " + invite.playStoreUrl + "\n" +
                "iPhone/iPad: abra o convite no Safari e use Compartilhar → Adicionar à Tela de Início."
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Indique e Ganhe")
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                context.startActivity(Intent.createChooser(send, "Compartilhar convite"))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "Não há aplicativo disponível para compartilhar.", Toast.LENGTH_LONG).show()
            } finally {
                onReferralConsumed()
            }
        }
    }

    // One bounded LazyColumn owns the entire Inbox scroll surface. Header,
    // message rows and pagination controls share the same scroll state, so
    // controls after the list remain reachable and message rows stay lazy.
    LazyColumn(
        state = listState,
        modifier = modifier.testTag("inbox-list"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        headerContent?.let { content ->
            item(key = "inbox-account-header") { content() }
        }
        item(key = "inbox-toolbar") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Seus avisos", style = MaterialTheme.typography.titleLarge)
                if (loaded != null) {
                    Text(
                        "${loaded.unreadCount} aviso${if (loaded.unreadCount == 1) "" else "s"} não lido${if (loaded.unreadCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                PwaFlowRow {
                    PwaOutlineButton(
                        "Atualizar",
                        onRefresh,
                        enabled = state !is NativeInboxUiState.Loading && !(loaded?.isRefreshing == true),
                    )
                    if (loaded != null) {
                        Box {
                            PwaOutlineButton("Menu", onClick = { menuExpanded = true })
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                if (loaded.unreadCount > 0) {
                                    DropdownMenuItem(
                                        text = { Text(if (loaded.isMarkingAllRead) "Marcando…" else "Marcar todas como lidas") },
                                        enabled = !loaded.isMarkingAllRead && !loaded.isClearingAll,
                                        onClick = { menuExpanded = false; onMarkAllRead() },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (loaded.isClearingAll) "Apagando…" else "Apagar todas as mensagens") },
                                    enabled = loaded.items.isNotEmpty() && !loaded.isClearingAll && !loaded.isMarkingAllRead,
                                    onClick = { menuExpanded = false; confirmClearAll = true },
                                )
                                DropdownMenuItem(text = { Text("Sair") }, onClick = { menuExpanded = false; onLogout() })
                            }
                        }
                    }
                }
            }
        }

        when (state) {
            NativeInboxUiState.Hidden -> Unit
            NativeInboxUiState.Loading -> item(key = "inbox-loading") {
                CircularProgressIndicator(modifier = Modifier.testTag("inbox-loading"))
                Text("Carregando avisos…")
            }
            NativeInboxUiState.SessionExpired -> item(key = "inbox-session-expired") {
                Text("Validando novamente sua sessão…")
            }
            is NativeInboxUiState.Failed -> item(key = "inbox-failed") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRefresh) { Text("Tentar novamente") }
                }
            }
            is NativeInboxUiState.Loaded -> {
                item(key = "inbox-filters") {
                    PwaFlowRow {
                        if (filter == "unread") PwaPrimaryButton("Não lidas (${state.unreadCount})", onClick = { filter = "unread" })
                        else PwaOutlineButton("Não lidas (${state.unreadCount})", onClick = {
                            stableUnreadIds = allItems.filterNot { it.isRead }.mapTo(linkedSetOf()) { it.deliveryId }
                            filter = "unread"
                        })
                        if (filter == "all") PwaPrimaryButton("Todas (${state.items.size})", onClick = { filter = "all" })
                        else PwaOutlineButton("Todas (${state.items.size})", onClick = { filter = "all" })
                    }
                }
                state.error?.let { message ->
                    item(key = "inbox-error") { Text(message, color = MaterialTheme.colorScheme.error) }
                }
                state.announcementError?.let { message ->
                    item(key = "announcement-error") {
                        Text("Não foi possível atualizar seu aviso pessoal: $message", color = MaterialTheme.colorScheme.error)
                    }
                }
                state.brandingError?.let { message ->
                    item(key = "branding-error") {
                        Text("Não foi possível carregar os dados da empresa: $message", color = MaterialTheme.colorScheme.error)
                    }
                }
                state.announcement?.let { announcement ->
                    item(key = "personal-announcement") { PersonalAnnouncementCard(announcement) }
                }
                item(key = "create-referral") {
                    Button(
                        onClick = onCreateReferral,
                        enabled = !state.isCreatingReferral,
                        modifier = Modifier.fillMaxWidth().testTag("create-referral"),
                    ) {
                        if (state.isCreatingReferral) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("🎁  INDIQUE E GANHE")
                    }
                }
                state.actionError?.let { message ->
                    item(key = "inbox-action-error") { Text(message, color = MaterialTheme.colorScheme.error) }
                }
                state.messageActionError?.let { message ->
                    item(key = "inbox-message-action-error") { Text(message, color = MaterialTheme.colorScheme.error) }
                }
                item(key = "inbox-branding") {
                    val branding = state.branding
                    PwaFlowRow(horizontalGap = 12.dp, verticalGap = 8.dp) {
                        if (branding?.brandLogoUrl != null) {
                            AsyncImage(
                                model = branding.brandLogoUrl,
                                contentDescription = branding.brandName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape),
                            )
                        } else {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(R.drawable.pwa_logo),
                                contentDescription = branding?.brandName ?: "Notifique-me",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(branding?.brandName ?: "Notifique-me", style = MaterialTheme.typography.titleMedium)
                            Text("Toque na mensagem para marcar como lida automaticamente.", style = MaterialTheme.typography.bodySmall)
                        }
                        whatsappUri(branding?.supportPhone)?.let { uri ->
                            PwaOutlineButton("WhatsApp", onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                    .onFailure {
                                        Toast.makeText(context, "Não foi possível abrir o WhatsApp.", Toast.LENGTH_LONG).show()
                                    }
                            })
                        }
                    }
                }
                if (visibleItems.isEmpty()) {
                    item(key = "inbox-empty") { Text("Nenhuma mensagem para mostrar agora.", modifier = Modifier.testTag("inbox-empty")) }
                } else {
                    items(visibleItems, key = { it.deliveryId }) { inboxItem ->
                        InboxItemCard(
                            item = inboxItem,
                            senderName = state.branding?.brandName?.takeIf { it.isNotBlank() } ?: "Admin",
                            senderLogoUrl = state.branding?.brandLogoUrl,
                            onMarkRead = dispatchMarkRead,
                            onSetFeedback = onSetFeedback,
                            onLoadImagePreview = onLoadImagePreview,
                            onOpenExternalImage = { url, title -> externalZoomImage = url to title },
                            onLoadAttachments = onLoadAttachments,
                            onPlayMedia = onPlayMedia,
                            imageIsLoading = state.previewDeliveryId == inboxItem.deliveryId && state.isLoadingImage,
                        )
                    }
                }
                if (state.isRefreshing) item(key = "inbox-refreshing") { Text("Atualizando…") }
                if (state.isMarkingAllRead) item(key = "inbox-marking-all") { Text("Marcando todas as mensagens como lidas…") }
                if (state.isClearingAll) item(key = "inbox-clearing-all") { Text("Apagando mensagens…") }
                if (state.nextOffset != null) {
                    item(key = "inbox-pagination") {
                        Button(
                            onClick = onLoadMore,
                            enabled = !state.isLoadingMore,
                            modifier = Modifier.fillMaxWidth().testTag("inbox-load-more"),
                        ) {
                            if (state.isLoadingMore) CircularProgressIndicator()
                            else Text("Carregar mais avisos")
                        }
                    }
                }
            }
        }
        footerContent?.let { content ->
            item(key = "inbox-account-footer") { content() }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Apagar todas as mensagens?") },
            text = { Text("Esta ação é permanente e não pode ser desfeita.") },
            confirmButton = {
                TextButton(onClick = { confirmClearAll = false; onClearAll() }) { Text("Apagar tudo") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Cancelar") }
            },
        )
    }

    loaded?.takeIf { it.previewDeliveryId != null }?.let { previewState ->
        val previewId = previewState.previewDeliveryId!!
        val previewItem = previewState.items.firstOrNull { it.deliveryId == previewId }
        NativeFullscreenImageDialog(
            title = previewState.previewTitle ?: previewItem?.title ?: "Imagem",
            imageModel = previewState.previewImageBytes,
            isLoading = previewState.isLoadingImage,
            error = previewState.imagePreviewError,
            onRetry = { onLoadImagePreview(previewId) },
            onDismiss = onCloseImagePreview,
            imageTestTag = "inbox-image-preview",
            loadingTestTag = "inbox-image-loading",
        )
    }

    externalZoomImage?.let { (url, title) ->
        NativeFullscreenImageDialog(
            title = title,
            imageModel = url,
            onDismiss = { externalZoomImage = null },
            imageTestTag = "inbox-image-preview",
        )
    }

    loaded?.takeIf { it.playbackDeliveryId != null }?.let { playbackState ->
        NativeFullscreenMediaDialog(
            title = playbackState.playbackTitle ?: if (playbackState.playbackIsAudio) "Áudio" else "Vídeo",
            playback = playbackState.playback,
            isAudio = playbackState.playbackIsAudio,
            isLoading = playbackState.playback == null && playbackState.playbackError == null,
            error = playbackState.playbackError,
            onRetry = onRetryMedia,
            onDismiss = onCloseMedia,
            loadingTestTag = "inbox-media-loading",
        )
    }

    loaded?.takeIf { it.attachmentsDeliveryId != null }?.let { attachmentsState ->
        val deliveryId = attachmentsState.attachmentsDeliveryId!!
        AlertDialog(
            onDismissRequest = onCloseAttachments,
            title = { Text(attachmentsState.attachmentsTitle ?: "Anexos") },
            text = {
                when {
                    attachmentsState.isLoadingAttachments -> CircularProgressIndicator(
                        modifier = Modifier.testTag("inbox-attachments-loading"),
                    )
                    attachmentsState.attachmentsError != null -> Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(attachmentsState.attachmentsError, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { onLoadAttachments(deliveryId) }) {
                            Text("Tentar novamente")
                        }
                    }
                    attachmentsState.attachments.isEmpty() -> Text("Nenhum anexo encontrado.")
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(attachmentsState.attachments, key = { it.id }) { attachment ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(attachment.filename, style = MaterialTheme.typography.bodyMedium)
                                    val attachmentFileKey = NativeMediaClient.fileKeyFromImageUrl(attachment.mediaUrl, BuildConfig.API_ORIGIN)
                                    val isVideoAttachment = NativeMediaClient.isLikelyVideoUrl(attachment.mediaUrl, BuildConfig.API_ORIGIN)
                                    val isAudioAttachment = NativeMediaClient.isLikelyAudioUrl(attachment.mediaUrl, BuildConfig.API_ORIGIN) && !isVideoAttachment
                                    when {
                                        isVideoAttachment || isAudioAttachment -> {
                                            if (isVideoAttachment && attachmentFileKey != null) {
                                                NativeInlineProtectedVideoPreview(
                                                    fileKey = attachmentFileKey,
                                                    contentDescription = attachment.filename,
                                                    onClick = {
                                                        attachment.mediaUrl?.let { onPlayMedia(deliveryId, it, attachment.filename) }
                                                    },
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    attachment.mediaUrl?.let { onPlayMedia(deliveryId, it, attachment.filename) }
                                                },
                                                modifier = Modifier.testTag("inbox-attachment-media-${attachment.id}"),
                                            ) {
                                                Text(if (isAudioAttachment) "Ouvir áudio" else "Reproduzir vídeo")
                                            }
                                        }
                                        attachmentFileKey != null -> {
                                            NativeInlineProtectedImagePreview(
                                                fileKey = attachmentFileKey,
                                                contentDescription = attachment.filename,
                                                onClick = {
                                                    attachment.mediaUrl?.let {
                                                        onLoadAttachmentPreview(deliveryId, it, attachment.filename)
                                                    }
                                                },
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    attachment.mediaUrl?.let {
                                                        onLoadAttachmentPreview(deliveryId, it, attachment.filename)
                                                    }
                                                },
                                                modifier = Modifier.testTag("inbox-attachment-preview-${attachment.id}"),
                                            ) { Text("Ver imagem") }
                                        }
                                        NativeMediaClient.isExternalHttpsImageUrl(attachment.mediaUrl, BuildConfig.API_ORIGIN) -> AsyncImage(
                                            model = attachment.mediaUrl,
                                            contentDescription = attachment.filename,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 320.dp)
                                                .clickable {
                                                    attachment.mediaUrl?.let { externalZoomImage = it to attachment.filename }
                                                },
                                        )
                                        else -> Text(
                                            "A pré-visualização deste formato ainda não está disponível no Android.",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onCloseAttachments) { Text("Fechar") } },
        )
    }
}

@Composable
private fun PersonalAnnouncementCard(announcement: NativePersonalAnnouncement) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("personal-announcement"),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Aviso da sua empresa", style = MaterialTheme.typography.titleMedium)
            Text(announcement.body, style = MaterialTheme.typography.bodyMedium)
            Text(
                "Este aviso permanece aqui até a empresa atualizá-lo ou desativá-lo.",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun InboxItemCard(
    item: NativeInboxItem,
    senderName: String,
    senderLogoUrl: String?,
    onMarkRead: (Long) -> Unit,
    onSetFeedback: (Long, String) -> Unit,
    onLoadImagePreview: (Long) -> Unit,
    onOpenExternalImage: (String, String) -> Unit,
    onLoadAttachments: (Long) -> Unit,
    onPlayMedia: (Long, String, String) -> Unit,
    imageIsLoading: Boolean,
) {
    val formattedDate = remember(item.createdAt.time) { formatInboxDate(item.createdAt.time) }
    Card(
        modifier = Modifier.fillMaxWidth()
            .testTag("inbox-item-${item.deliveryId}")
            .clickable(enabled = !item.isRead) { onMarkRead(item.deliveryId) },
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (senderLogoUrl != null) {
                        AsyncImage(
                            model = senderLogoUrl,
                            contentDescription = senderName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape),
                        )
                    } else {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.pwa_logo),
                            contentDescription = senderName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(senderName, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(if (item.isRead) "Lida" else "Não lida", style = MaterialTheme.typography.labelMedium)
                            if (item.priority == "urgent") PwaBadge("URGENTE", background = Pwa.Primary, foreground = androidx.compose.ui.graphics.Color.White)
                            else if (item.priority == "important") PwaBadge("IMPORTANTE", background = Pwa.Yellow, foreground = androidx.compose.ui.graphics.Color.Black)
                        }
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                    }
                }
                Text(formattedDate, style = MaterialTheme.typography.labelSmall)
            }
            LinkifiedText(item.content)
            val uploadKey = NativeMediaClient.fileKeyFromImageUrl(item.imageUrl, BuildConfig.API_ORIGIN)
            val isVideoItem = NativeMediaClient.isLikelyVideoUrl(item.imageUrl, BuildConfig.API_ORIGIN)
            val isAudioItem = NativeMediaClient.isLikelyAudioUrl(item.imageUrl, BuildConfig.API_ORIGIN) && !isVideoItem
            when {
                isVideoItem || isAudioItem -> {
                    if (isVideoItem && uploadKey != null) {
                        NativeInlineProtectedVideoPreview(
                            fileKey = uploadKey,
                            contentDescription = item.title,
                            onClick = { item.imageUrl?.let { onPlayMedia(item.deliveryId, it, item.title) } },
                            modifier = Modifier.testTag("inbox-video-thumb-${item.deliveryId}"),
                        )
                    }
                    OutlinedButton(
                        onClick = { item.imageUrl?.let { onPlayMedia(item.deliveryId, it, item.title) } },
                        modifier = Modifier.testTag("inbox-media-open-${item.deliveryId}"),
                    ) {
                        Text(if (isAudioItem) "Ouvir áudio" else "Reproduzir vídeo")
                    }
                }
                uploadKey != null -> {
                    NativeInlineProtectedImagePreview(
                        fileKey = uploadKey,
                        contentDescription = item.title,
                        onClick = { onLoadImagePreview(item.deliveryId) },
                        modifier = Modifier.testTag("inbox-image-thumb-${item.deliveryId}"),
                    )
                    OutlinedButton(
                        onClick = { onLoadImagePreview(item.deliveryId) },
                        enabled = !imageIsLoading,
                        modifier = Modifier.testTag("inbox-image-load-${item.deliveryId}"),
                    ) {
                        if (imageIsLoading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Ver imagem")
                    }
                }
                NativeMediaClient.isExternalHttpsImageUrl(item.imageUrl, BuildConfig.API_ORIGIN) -> AsyncImage(
                    model = item.imageUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .clickable { item.imageUrl?.let { onOpenExternalImage(it, item.title) } }
                        .testTag("inbox-external-image-${item.deliveryId}"),
                )
            }
            if (item.imageUrl != null || item.attachmentCount > 0) {
                OutlinedButton(
                    onClick = { onLoadAttachments(item.deliveryId) },
                    modifier = Modifier.testTag("inbox-attachments-open-${item.deliveryId}"),
                ) { Text(if (item.attachmentCount > 1) "Ver anexos (${item.attachmentCount})" else "Ver anexos") }
            }
            val options = item.feedbackOptions.ifEmpty { NATIVE_LEGACY_FEEDBACK_OPTIONS }
            if (options.isNotEmpty()) {
                PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                    options.forEach { option ->
                        TextButton(
                            onClick = { onSetFeedback(item.deliveryId, option.key) },
                            enabled = item.feedback == null,
                        ) {
                            Text("${option.emoji} ${option.label}")
                        }
                    }
                }
                item.feedback?.let { selected ->
                    val label = options.firstOrNull { it.key == selected }?.label ?: selected
                    Text("Resposta enviada: $label", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun whatsappUri(phone: String?): Uri? {
    val digits = phone.orEmpty().filter(Char::isDigit)
    if (digits.length !in 10..15) return null
    val message = Uri.encode("Olá! Preciso de ajuda com as notificações do app.")
    return Uri.parse("https://wa.me/$digits?text=$message")
}

private fun formatInboxDate(epochMillis: Long): String =
    SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale.getDefault()).format(epochMillis)

private val NATIVE_URL_REGEX = Regex("(https?://[^\\s]+|www\\.[^\\s]+)", RegexOption.IGNORE_CASE)

@Composable
private fun LinkifiedText(text: String) {
    if (!NATIVE_URL_REGEX.containsMatchIn(text)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val context = LocalContext.current
    val annotated = buildAnnotatedString {
        var cursor = 0
        NATIVE_URL_REGEX.findAll(text).forEach { match ->
            append(text.substring(cursor, match.range.first))
            val raw = match.value
            val trailing = raw.takeLastWhile { it in ".,;:!?)]" }
            val clean = if (trailing.isEmpty()) raw else raw.dropLast(trailing.length)
            val href = if (clean.startsWith("http", ignoreCase = true)) clean else "https://$clean"
            pushStringAnnotation("url", href)
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            ) { append(clean) }
            pop()
            append(trailing)
            cursor = match.range.last + 1
        }
        append(text.substring(cursor))
    }

    ClickableText(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        onClick = { offset ->
            annotated.getStringAnnotations("url", offset, offset).firstOrNull()?.item?.let { value ->
                val uri = runCatching { Uri.parse(value) }.getOrNull()
                if (uri?.scheme.equals("https", true) || uri?.scheme.equals("http", true)) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { Toast.makeText(context, "Não foi possível abrir este link.", Toast.LENGTH_LONG).show() }
                }
            }
        },
    )
}
