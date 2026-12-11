package work.notifique_me.nativeapp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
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
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Seus avisos", style = MaterialTheme.typography.titleLarge)
                    if (loaded != null) {
                        Text(
                            if (loaded.unreadCount == 1) "1 aviso não lido" else "${loaded.unreadCount} avisos não lidos",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = state !is NativeInboxUiState.Loading && !(loaded?.isRefreshing == true),
                    ) { Text("Atualizar") }
                    if (loaded != null) {
                        Box {
                            OutlinedButton(onClick = { menuExpanded = true }) { Text("Menu") }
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (branding?.brandLogoUrl != null) {
                            AsyncImage(
                                model = branding.brandLogoUrl,
                                contentDescription = branding.brandName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(branding?.brandName ?: "Notifique-me", style = MaterialTheme.typography.titleMedium)
                            Text("Toque na mensagem para marcar como lida automaticamente.", style = MaterialTheme.typography.bodySmall)
                        }
                        whatsappUri(branding?.supportPhone)?.let { uri ->
                            OutlinedButton(onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                    .onFailure {
                                        Toast.makeText(context, "Não foi possível abrir o WhatsApp.", Toast.LENGTH_LONG).show()
                                    }
                            }) { Text("WhatsApp") }
                        }
                    }
                }
                item(key = "inbox-filters") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (filter == "unread") Button(onClick = { filter = "unread" }, modifier = Modifier.weight(1f)) {
                            Text("Não lidas (${state.unreadCount})")
                        } else OutlinedButton(onClick = {
                            stableUnreadIds = allItems.filterNot { it.isRead }.mapTo(linkedSetOf()) { it.deliveryId }
                            filter = "unread"
                        }, modifier = Modifier.weight(1f)) {
                            Text("Não lidas (${state.unreadCount})")
                        }
                        if (filter == "all") Button(onClick = { filter = "all" }, modifier = Modifier.weight(1f)) {
                            Text("Todas (${state.items.size})")
                        } else OutlinedButton(onClick = { filter = "all" }, modifier = Modifier.weight(1f)) {
                            Text("Todas (${state.items.size})")
                        }
                    }
                }
                if (visibleItems.isEmpty()) {
                    item(key = "inbox-empty") { Text("Nenhuma mensagem para mostrar agora.", modifier = Modifier.testTag("inbox-empty")) }
                } else {
                    items(visibleItems, key = { it.deliveryId }) { inboxItem ->
                        InboxItemCard(inboxItem, dispatchMarkRead, onSetFeedback)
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
    onMarkRead: (Long) -> Unit,
    onSetFeedback: (Long, String) -> Unit,
) {
    val formattedDate = remember(item.createdAt.time) { formatInboxDate(item.createdAt.time) }
    Card(
        modifier = Modifier.fillMaxWidth()
            .testTag("inbox-item-${item.deliveryId}")
            .clickable(enabled = !item.isRead) { onMarkRead(item.deliveryId) },
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(if (item.isRead) "Lida" else "Não lida", style = MaterialTheme.typography.labelMedium)
            }
            Text(item.content, style = MaterialTheme.typography.bodyMedium)
            val options = item.feedbackOptions.ifEmpty { NATIVE_LEGACY_FEEDBACK_OPTIONS }
            if (options.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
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
            Text(formattedDate, style = MaterialTheme.typography.labelSmall)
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
