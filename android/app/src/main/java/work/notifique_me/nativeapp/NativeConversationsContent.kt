@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import work.notifique_me.nativeapp.auth.NativeDelivery
import work.notifique_me.nativeapp.auth.NativeInboxAttachment
import work.notifique_me.nativeapp.auth.NativeMessagesUiState
import work.notifique_me.nativeapp.auth.NativeSentMessage

/** Tenant option used by the owner selector of the PWA (`superadmin.listTenants`). */
internal data class NativeOwnerTenant(val id: Long, val name: String)

/**
 * `/conversations` of the PWA (`client/src/pages/Notifications.tsx`): a search bar, the
 * owner tenant selector, the sent-messages toolbar and a 340dp thread rail next to the
 * thread detail. On compact widths the rail and the detail become two views with an
 * explicit "Voltar para conversas" action, exactly like the PWA `mobileMode`.
 */
@Composable
internal fun NativeConversationsContent(
    state: NativeMessagesUiState,
    window: PwaWindowInfo,
    ownerTenants: List<NativeOwnerTenant>,
    selectedTenantId: Long?,
    onSelectTenant: (Long) -> Unit,
    onRefresh: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onPurge: (String, String?, String?, Int?) -> Unit,
    onOpenDetails: (Long) -> Unit,
    onCloseDetails: () -> Unit,
    onOpenAttachment: (NativeInboxAttachment) -> Unit,
    onCloseAttachmentPreview: () -> Unit,
    onSearch: (String) -> Unit,
    onCompose: () -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var mobileDetail by rememberSaveable { mutableStateOf(false) }
    var purgeOpen by remember { mutableStateOf(false) }
    var purgeMode by remember { mutableStateOf("all") }
    var purgeFrom by remember { mutableStateOf("") }
    var purgeTo by remember { mutableStateOf("") }
    var purgeDays by remember { mutableStateOf("30") }
    var purgeConfirmation by remember { mutableStateOf("") }
    var purgeValidationError by remember { mutableStateOf<String?>(null) }
    var tenantMenu by remember { mutableStateOf(false) }

    LaunchedEffect(search) {
        val term = search.trim()
        val applied = (state as? NativeMessagesUiState.Loaded)?.search.orEmpty()
        if (term != applied) {
            kotlinx.coroutines.delay(300)
            onSearch(term)
        }
    }

    val loaded = state as? NativeMessagesUiState.Loaded
    val threads = remember(loaded?.messages) { nativeThreads(loaded?.messages.orEmpty()) }
    val selectedThread = remember(threads, selectedKey) {
        threads.firstOrNull { it.key == selectedKey } ?: threads.firstOrNull()
    }

    LaunchedEffect(threads) {
        if (threads.isNotEmpty() && threads.none { it.key == selectedKey }) {
            selectedKey = threads.first().key
            if (!window.compact) threads.first().primary?.let { onOpenDetails(it.id) }
        }
    }
    LaunchedEffect(loaded?.selectedId, selectedThread?.key) {
        val primary = selectedThread?.primary ?: return@LaunchedEffect
        if (loaded?.selectedId != primary.id && !window.compact) onOpenDetails(primary.id)
    }
    BackHandler(enabled = window.compact && mobileDetail) {
        mobileDetail = false
        onCloseDetails()
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Top bar: stack search above actions on compact phones so the search field never collapses to 0dp.
        val toolbarButtons: @Composable () -> Unit = {
            PwaFlowRow(modifier = if (window.compact) Modifier.fillMaxWidth() else Modifier.widthIn(max = 560.dp)) {
                if (ownerTenants.isNotEmpty()) {
                    Box {
                        PwaOutlineButton(
                            text = "Tenant: " + (ownerTenants.firstOrNull { it.id == selectedTenantId }?.name ?: "selecionar"),
                            onClick = { tenantMenu = true },
                        )
                        DropdownMenu(expanded = tenantMenu, onDismissRequest = { tenantMenu = false }) {
                            ownerTenants.forEach { tenant ->
                                DropdownMenuItem(
                                    text = { Text(tenant.name, style = Pwa.BodySm) },
                                    onClick = {
                                        tenantMenu = false
                                        onSelectTenant(tenant.id)
                                    },
                                )
                            }
                        }
                    }
                }
                PwaOutlineButton(
                    text = "Atualizar",
                    onClick = onRefresh,
                    enabled = loaded?.pageLoading != true,
                )
                PwaOutlineButton(
                    text = "Apagar enviadas",
                    onClick = {
                        purgeValidationError = null
                        purgeConfirmation = ""
                        purgeOpen = true
                    },
                    enabled = loaded?.purgeLoading != true,
                )
                PwaPrimaryButton("Nova mensagem", onClick = onCompose)
            }
        }
        if (window.compact) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PwaTextField(
                    value = search,
                    onValueChange = { search = it.take(120) },
                    label = "Buscar por título, conteúdo ou destinatário...",
                    modifier = Modifier.fillMaxWidth(),
                )
                toolbarButtons()
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                PwaTextField(
                    value = search,
                    onValueChange = { search = it.take(120) },
                    label = "Buscar por título, conteúdo ou destinatário...",
                    modifier = Modifier.weight(1f).widthIn(max = 576.dp),
                )
                toolbarButtons()
            }
        }

        when (state) {
            NativeMessagesUiState.Hidden -> Unit
            NativeMessagesUiState.Loading -> PwaLoadingRow("Carregando mensagens…")
            is NativeMessagesUiState.Failed -> PwaErrorPanel(state.message, onRefresh)
            is NativeMessagesUiState.Loaded -> {
                state.error?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.Primary) }
                state.purgeMessage?.let { PwaText(it, style = Pwa.BodySm, color = Pwa.MutedForeground) }
                ConversationMain(
                    state = state,
                    threads = threads,
                    selectedThread = selectedThread,
                    compact = window.compact,
                    mobileDetail = mobileDetail,
                    onSelect = { thread ->
                        selectedKey = thread.key
                        thread.primary?.let { onOpenDetails(it.id) }
                        if (window.compact) mobileDetail = true
                    },
                    onBack = {
                        mobileDetail = false
                        onCloseDetails()
                    },
                    onPreviousPage = onPreviousPage,
                    onNextPage = onNextPage,
                    onOpenDetails = onOpenDetails,
                    onOpenAttachment = onOpenAttachment,
                )
            }
        }
    }

    if (purgeOpen) {
        NativePurgeDialog(
            mode = purgeMode,
            onMode = { purgeMode = it },
            from = purgeFrom,
            onFrom = { purgeFrom = it },
            to = purgeTo,
            onTo = { purgeTo = it },
            days = purgeDays,
            onDays = { purgeDays = it.filter(Char::isDigit) },
            confirmation = purgeConfirmation,
            onConfirmation = { purgeConfirmation = it },
            validationError = purgeValidationError,
            loading = (state as? NativeMessagesUiState.Loaded)?.purgeLoading == true,
            onDismiss = { purgeOpen = false },
            onConfirm = {
                val days = purgeDays.toIntOrNull()
                purgeValidationError = when {
                    purgeConfirmation != "APAGAR" -> "Digite APAGAR para confirmar."
                    purgeMode == "range" && (purgeFrom.isBlank() || purgeTo.isBlank()) -> "Informe as duas datas."
                    purgeMode == "older_than_days" && (days == null || days !in 1..3650) -> "Informe entre 1 e 3650 dias."
                    else -> null
                }
                if (purgeValidationError == null) {
                    onPurge(purgeMode, purgeFrom.ifBlank { null }, purgeTo.ifBlank { null }, days)
                    purgeOpen = false
                }
            },
        )
    }

    val previewState = (state as? NativeMessagesUiState.Loaded)?.takeIf { it.attachmentPreviewTitle != null }
    previewState?.let { preview ->
        if (preview.attachmentPlayback != null) {
            NativeFullscreenMediaDialog(
                title = preview.attachmentPlaybackTitle ?: preview.attachmentPreviewTitle ?: "Mídia",
                playback = preview.attachmentPlayback,
                isAudio = preview.attachmentPlaybackIsAudio,
                onDismiss = onCloseAttachmentPreview,
            )
        } else {
            NativeFullscreenImageDialog(
                title = preview.attachmentPreviewTitle ?: "Anexo",
                imageModel = preview.attachmentPreviewBytes,
                isLoading = preview.attachmentPreviewLoading,
                error = preview.attachmentPreviewError,
                onDismiss = onCloseAttachmentPreview,
                imageTestTag = "native-image-preview",
                loadingTestTag = "admin-history-attachment-loading",
                errorTestTag = "admin-history-attachment-error",
            )
        }
    }
}

@Composable
private fun ConversationMain(
    state: NativeMessagesUiState.Loaded,
    threads: List<NativeThread>,
    selectedThread: NativeThread?,
    compact: Boolean,
    mobileDetail: Boolean,
    onSelect: (NativeThread) -> Unit,
    onBack: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onOpenDetails: (Long) -> Unit,
    onOpenAttachment: (NativeInboxAttachment) -> Unit,
) {
    PwaSurface(padding = 0.dp) {
        // Card header: "Enviadas" + total (PWA lines 1131-1136).
        Row(
            Modifier.fillMaxWidth().background(Pwa.SidebarAccent).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PwaText("Enviadas", style = Pwa.BodySm, color = Pwa.MutedForeground)
            PwaText("${state.total} mensagens", style = Pwa.BodySm, color = Pwa.MutedForeground)
        }
        PwaDivider()
        when {
            compact && mobileDetail && selectedThread != null -> ThreadDetail(
                thread = selectedThread,
                state = state,
                compact = true,
                onBack = onBack,
                onSelectMessage = onOpenDetails,
                onOpenAttachment = onOpenAttachment,
                modifier = Modifier.fillMaxWidth(),
            )
            compact -> ThreadRail(
                threads = threads,
                selected = null,
                onSelect = onSelect,
                modifier = Modifier.fillMaxWidth(),
                pagination = { Pagination(state, onPreviousPage, onNextPage) },
            )
            else -> Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(340.dp)) {
                    ThreadRail(
                        threads = threads,
                        selected = selectedThread,
                        onSelect = onSelect,
                        modifier = Modifier.fillMaxSize(),
                        pagination = { Pagination(state, onPreviousPage, onNextPage) },
                    )
                }
                Box(Modifier.width(2.dp).heightIn(min = 520.dp).background(Pwa.Border))
                Box(Modifier.weight(1f)) {
                    if (selectedThread == null) {
                        PwaText(
                            "Selecione uma conversa para ver os detalhes.",
                            style = Pwa.BodySm,
                            color = Pwa.MutedForeground,
                            modifier = Modifier.padding(32.dp),
                        )
                    } else {
                        ThreadDetail(
                            thread = selectedThread,
                            state = state,
                            compact = false,
                            onBack = {},
                            onSelectMessage = onOpenDetails,
                            onOpenAttachment = onOpenAttachment,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Pagination(state: NativeMessagesUiState.Loaded, onPrevious: () -> Unit, onNext: () -> Unit) {
    if (state.total <= state.pageSize) return
    val pageCount = if (state.total == 0) 1 else (state.total + state.pageSize - 1) / state.pageSize
    val currentPage = if (state.total == 0) 1 else state.offset / state.pageSize + 1
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PwaFlowRow {
            PwaOutlineButton("Anterior", onPrevious, enabled = !state.pageLoading && state.offset > 0)
            PwaText("Página $currentPage de $pageCount", style = Pwa.BodyXs, color = Pwa.MutedForeground)
            PwaOutlineButton(
                "Próxima",
                onNext,
                enabled = !state.pageLoading && state.offset + state.pageSize < state.total,
            )
        }
        if (state.pageLoading) PwaLoadingRow("Carregando página…")
    }
}

@Composable
private fun ThreadRail(
    threads: List<NativeThread>,
    selected: NativeThread?,
    onSelect: (NativeThread) -> Unit,
    modifier: Modifier,
    pagination: @Composable () -> Unit,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PwaText("Conversas", style = Pwa.Label)
            PwaText("${threads.size}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
        }
        if (threads.isEmpty()) {
            PwaText(
                "Nenhuma conversa encontrada com os filtros atuais.",
                style = Pwa.BodySm,
                color = Pwa.MutedForeground,
                modifier = Modifier.padding(24.dp),
            )
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 640.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(threads, key = { it.key }) { thread ->
                    ThreadRailItem(thread, thread.key == selected?.key) { onSelect(thread) }
                }
            }
        }
        pagination()
    }
}

@Composable
private fun ThreadRailItem(thread: NativeThread, active: Boolean, onClick: () -> Unit) {
    val background = if (active) Pwa.SidebarAccent else Pwa.Background
    Column(
        Modifier
            .fillMaxWidth()
            .background(background)
            .border(1.dp, if (active) Pwa.MutedForeground else Pwa.Border)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("conversation-${thread.key}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(thread.title)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PwaText(
                        thread.title,
                        style = Pwa.BodySm.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PwaBadge(thread.type.label)
                }
                thread.subtitle?.takeIf { it.isNotBlank() }?.let {
                    PwaText(it, style = Pwa.BodyXs, color = Pwa.MutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PwaText(
                    thread.lastTitle + if (thread.lastBody.isNotBlank()) " — ${thread.lastBody}" else "",
                    style = Pwa.BodyXs,
                    color = Pwa.MutedForeground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PwaText("${thread.read}/${thread.delivered} lidas", style = Pwa.Caption, color = Pwa.MutedForeground)
                    if (thread.mediaCount > 0) {
                        PwaText("• mídia: ${thread.images} img / ${thread.videos} vid / ${thread.files} arq", style = Pwa.Caption, color = Pwa.MutedForeground)
                    }
                    if (thread.failed > 0) PwaText("• falhas: ${thread.failed}", style = Pwa.Caption, color = Pwa.Primary)
                }
            }
            PwaText(shortDate(thread.lastAt), style = Pwa.Caption, color = Pwa.MutedForeground)
        }
    }
}

@Composable
private fun ThreadDetail(
    thread: NativeThread,
    state: NativeMessagesUiState.Loaded,
    compact: Boolean,
    onBack: () -> Unit,
    onSelectMessage: (Long) -> Unit,
    onOpenAttachment: (NativeInboxAttachment) -> Unit,
    modifier: Modifier,
) {
    // PwaPage already provides the single vertical scroll; nesting verticalScroll here crashed
    // with IllegalStateException whenever a conversation thread was opened.
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (compact) {
            PwaTextButton("‹ Voltar para conversas", onBack)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(thread.title)
            Column(Modifier.weight(1f)) {
                PwaText(thread.title, style = Pwa.Body.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                thread.subtitle?.takeIf { it.isNotBlank() }?.let {
                    PwaText(it, style = Pwa.BodySm, color = Pwa.MutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                PwaText("Métricas", style = Pwa.BodyXs, color = Pwa.MutedForeground)
                PwaText("${thread.read}/${thread.delivered} lidas", style = Pwa.BodySm.copy(fontWeight = FontWeight.Medium))
                if (thread.failed > 0) PwaText("${thread.failed} falhas", style = Pwa.BodyXs, color = Pwa.Primary)
            }
        }
        PwaFlowRow {
            PwaText("${thread.items.size} mensagens", style = Pwa.BodyXs, color = Pwa.MutedForeground)
            if (thread.mediaCount > 0) {
                PwaText(
                    "• anexos: ${thread.images} imagens / ${thread.videos} vídeos / ${thread.files} arquivos",
                    style = Pwa.BodyXs,
                    color = Pwa.MutedForeground,
                )
            }
        }
        val threadFeedback = thread.items.mapNotNull { state.feedbackSummary[it.id] }
        val feedbackCounts = threadFeedback.flatMap { it.counts.entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { (_, values) -> values.sum() }
        val responderNames = state.feedbackResponders.map { it.name }.distinct()
        PwaSurface(background = Pwa.SidebarAccent, padding = 12.dp) {
            PwaText("Interações", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
            PwaText("${threadFeedback.sumOf { it.total }} respostas", style = Pwa.BodyXs, color = Pwa.MutedForeground)
            if (feedbackCounts.isNotEmpty()) {
                PwaText(
                    feedbackCounts.entries.joinToString(" • ") { (key, count) -> "$key: $count" },
                    style = Pwa.BodyXs,
                )
            }
            PwaText(
                if (responderNames.isEmpty()) "Clientes que responderam: nenhum carregado para a mensagem selecionada"
                else "Clientes que responderam: ${responderNames.joinToString(", ")}",
                style = Pwa.BodyXs,
                color = Pwa.MutedForeground,
            )
        }
        PwaDivider()
        thread.items.forEach { message ->
            ThreadMessageCard(
                message = message,
                active = message.id == state.selectedId,
                onClick = { onSelectMessage(message.id) },
            )
        }
        val inspected = thread.items.firstOrNull { it.id == state.selectedId } ?: thread.primary
        if (inspected != null && inspected.id == state.selectedId) {
            DeliveryMap(inspected, state, onOpenAttachment)
        }
    }
}

@Composable
private fun ThreadMessageCard(message: NativeSentMessage, active: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (active) Pwa.SidebarAccent else Pwa.Background)
            .border(1.dp, if (active) Pwa.Primary else Pwa.Border)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PwaText(message.title, style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
            PwaText(shortDate(message.createdAt), style = Pwa.Caption, color = Pwa.MutedForeground)
        }
        PwaText(message.content, style = Pwa.BodySm, color = Pwa.SecondaryForeground)
        PwaText(
            "Para: ${message.recipientLabel} • Entregues: ${message.delivered} • Lidas: ${message.read}" +
                if (message.failed > 0) " • Falhas: ${message.failed}" else "",
            style = Pwa.Caption,
            color = Pwa.MutedForeground,
        )
    }
}

@Composable
private fun DeliveryMap(
    message: NativeSentMessage,
    state: NativeMessagesUiState.Loaded,
    onOpenAttachment: (NativeInboxAttachment) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PwaSurface(background = Pwa.Background, padding = 12.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PwaText("Mapa de envios da última mensagem", style = Pwa.BodySm.copy(fontWeight = FontWeight.Medium))
                PwaText("#${message.id}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
            }
            if (state.detailLoading) {
                Spacer(Modifier.height(8.dp))
                PwaLoadingRow("Consultando entregas…")
            }
            state.summary?.let { summary ->
                Spacer(Modifier.height(8.dp))
                PwaText("Total: ${summary.total} • Enviadas: ${summary.sent} • Lidas: ${summary.read}", style = Pwa.BodyXs)
                PwaText("Falhas: ${summary.failed} • Pendentes: ${summary.pending}", style = Pwa.BodyXs)
            }
            if (state.attachmentsLoading) {
                Spacer(Modifier.height(8.dp))
                PwaLoadingRow("Consultando anexos…")
            } else if (state.attachmentsError != null) {
                PwaText(state.attachmentsError, style = Pwa.BodyXs, color = Pwa.Primary)
            }
        }
        if (state.attachments.isNotEmpty()) {
            PwaText("Anexos", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
            state.attachments.forEach { attachment ->
                AttachmentRow(attachment, onOpenAttachment)
            }
        }
        if (state.feedbackResponders.isNotEmpty()) {
            PwaText("Quem respondeu", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
            state.feedbackResponders.forEach { responder ->
                PwaText(
                    "${responder.name}: ${responder.feedback}" + (responder.email?.let { " ($it)" } ?: ""),
                    style = Pwa.BodyXs,
                    color = Pwa.MutedForeground,
                )
            }
        }
        if (state.deliveries.isNotEmpty()) {
            PwaText("Entregas", style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
            state.deliveries.forEach { delivery -> DeliveryRow(delivery) }
        } else if (!state.detailLoading && state.summary != null) {
            PwaText("Nenhuma entrega registrada para esta mensagem.", style = Pwa.BodyXs, color = Pwa.MutedForeground)
        }
    }
}

@Composable
private fun AttachmentRow(attachment: NativeInboxAttachment, onOpen: (NativeInboxAttachment) -> Unit) {
    val fileKey = work.notifique_me.nativeapp.api.NativeMediaClient.fileKeyFromImageUrl(attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN)
    val isVideo = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyVideoUrl(attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN)
    val isAudio = work.notifique_me.nativeapp.api.NativeMediaClient.isLikelyAudioUrl(attachment.mediaUrl, work.notifique_me.nativeapp.BuildConfig.API_ORIGIN) && !isVideo
    val isImage = fileKey != null && !isVideo && !isAudio
    PwaSurface(background = Pwa.Card, padding = 10.dp) {
        PwaText(attachment.filename, style = Pwa.BodySm)
        if (isImage && fileKey != null) {
            Spacer(Modifier.height(6.dp))
            NativeInlineProtectedImagePreview(
                fileKey = fileKey,
                contentDescription = attachment.filename,
                onClick = { onOpen(attachment) },
            )
        } else if (isVideo && fileKey != null) {
            Spacer(Modifier.height(6.dp))
            NativeInlineProtectedVideoPreview(
                fileKey = fileKey,
                contentDescription = attachment.filename,
                onClick = { onOpen(attachment) },
            )
        }
        if (isImage || isVideo || isAudio) {
            Spacer(Modifier.height(6.dp))
            PwaOutlineButton(
                text = when {
                    isImage -> "Ver imagem"
                    isAudio -> "Ouvir áudio"
                    else -> "Reproduzir vídeo"
                },
                onClick = { onOpen(attachment) },
                modifier = Modifier.testTag("admin-history-attachment-open-${attachment.id}"),
            )
        } else {
            PwaText("Pré-visualização não disponível para este formato.", style = Pwa.BodyXs, color = Pwa.MutedForeground)
        }
    }
}

@Composable
private fun DeliveryRow(delivery: NativeDelivery) {
    PwaSurface(background = Pwa.SidebarAccent, padding = 10.dp) {
        PwaText(delivery.name, style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold))
        delivery.email?.let { PwaText(it, style = Pwa.BodyXs, color = Pwa.MutedForeground) }
        if (delivery.groupNames.isNotEmpty()) {
            PwaText("Grupos: ${delivery.groupNames.joinToString(", ")}", style = Pwa.BodyXs, color = Pwa.MutedForeground)
        }
        val status = when {
            delivery.status == "failed" -> "Falha no envio"
            delivery.isRead -> "Lida"
            delivery.status == "sent" || delivery.status == "delivered" -> "Enviada"
            delivery.status == "pending" -> "Pendente"
            delivery.status == "processing" -> "Processando"
            else -> delivery.status
        }
        PwaText(status, style = Pwa.BodyXs)
        delivery.feedback?.let { PwaText("Feedback: $it", style = Pwa.BodyXs, color = Pwa.MutedForeground) }
        delivery.errorMessage?.let { PwaText(it, style = Pwa.BodyXs, color = Pwa.Primary) }
        (delivery.readAt ?: delivery.deliveredAt)?.let {
            PwaText((if (delivery.readAt != null) "Lida em: " else "Enviada em: ") + shortDate(it), style = Pwa.Caption, color = Pwa.MutedForeground)
        }
    }
}

@Composable
private fun Avatar(title: String) {
    Box(
        Modifier
            .size(36.dp)
            .background(Pwa.Primary.copy(alpha = 0.18f), CircleShape)
            .border(1.dp, Pwa.Primary.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        PwaText(NativeThread.initials(title), style = Pwa.BodyXs.copy(fontWeight = FontWeight.Bold), color = Pwa.Primary)
    }
}

@Composable
private fun NativePurgeDialog(
    mode: String,
    onMode: (String) -> Unit,
    from: String,
    onFrom: (String) -> Unit,
    to: String,
    onTo: (String) -> Unit,
    days: String,
    onDays: (String) -> Unit,
    confirmation: String,
    onConfirmation: (String) -> Unit,
    validationError: String?,
    loading: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text("Apagar mensagens enviadas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A operação é permanente e apaga somente suas mensagens do tenant.")
                PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                    listOf("all" to "Todas", "range" to "Período", "older_than_days" to "Antigas").forEach { (value, label) ->
                        if (mode == value) PwaPrimaryButton(label, onClick = { onMode(value) })
                        else PwaOutlineButton(label, onClick = { onMode(value) })
                    }
                }
                if (mode == "range") {
                    OutlinedTextField(value = from, onValueChange = onFrom, label = { Text("De (AAAA-MM-DD)") }, singleLine = true)
                    OutlinedTextField(value = to, onValueChange = onTo, label = { Text("Até (AAAA-MM-DD)") }, singleLine = true)
                }
                if (mode == "older_than_days") {
                    OutlinedTextField(
                        value = days,
                        onValueChange = onDays,
                        label = { Text("Manter últimos dias") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = onConfirmation,
                    label = { Text("Digite APAGAR para confirmar") },
                    singleLine = true,
                )
                validationError?.let { Text(it, color = Pwa.Primary) }
            }
        },
        confirmButton = { Button(onClick = onConfirm, enabled = !loading) { Text("Apagar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** `dd/MM/yyyy às HH:mm` used by the PWA thread rail. */
private fun shortDate(value: String?): String {
    if (value.isNullOrBlank()) return ""
    val instant = runCatching { java.time.OffsetDateTime.parse(value) }
        .recoverCatching { java.time.Instant.parse(value).atOffset(java.time.ZoneOffset.UTC) }
        .getOrNull() ?: return value
    val local = instant.atZoneSameInstant(java.time.ZoneId.systemDefault())
    return java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").format(local)
}
