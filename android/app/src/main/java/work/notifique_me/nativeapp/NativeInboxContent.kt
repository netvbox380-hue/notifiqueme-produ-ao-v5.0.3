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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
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
    scrollContainer: Boolean = true,
) {
    val context = LocalContext.current
    val loaded = state as? NativeInboxUiState.Loaded
    val allItems = loaded?.items.orEmpty()
    var filter by remember { mutableStateOf("unread") }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Mirror the PWA's stable "Não lidas" snapshot. Reading a message changes
    // its visual state but must not remove it from the current list session;
    // leaving and re-entering the tab is the explicit request to refresh the set.
    // Initialize from the first available page synchronously. A LaunchedEffect-only
    // initialization leaves the default unread tab empty for the first frame and
    // makes immediate user/test interactions race the coroutine scheduler.
    var stableUnreadIds by remember {
        mutableStateOf<Set<Long>>(
            allItems.filterNot { it.isRead }.mapTo(linkedSetOf()) { it.deliveryId },
        )
    }

    // Preserve IDs that became read during this tab session, add newly-arrived
    // unread deliveries, and remove only deliveries no longer present in the inbox.
    LaunchedEffect(allItems) {
        val currentIds = allItems.mapTo(hashSetOf()) { it.deliveryId }
        val retainedIds = stableUnreadIds.filterTo(linkedSetOf()) { it in currentIds }
        val newlyUnreadIds = allItems
            .filterNot { it.isRead }
            .mapTo(linkedSetOf()) { it.deliveryId }
        stableUnreadIds = retainedIds + newlyUnreadIds
    }

    val visibleItems = if (filter == "all") {
        allItems
    } else {
        allItems.filter { it.deliveryId in stableUnreadIds }
    }

    // Match the PWA's visibility rule: an unread message is marked read after
    // at least 60% of its card remains visible for 700 ms. Only one request is
    // issued at a time; after the list refreshes, the next visible item is handled.
    LaunchedEffect(loaded?.items, visibleItems, listState) {
        if (loaded == null) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            info.visibleItemsInfo.mapNotNull { item ->
                val id = item.key as? Long ?: return@mapNotNull null
                if (item.size <= 0) return@mapNotNull null
                val visible = (minOf(item.offset + item.size, info.viewportEndOffset) -
                    maxOf(item.offset, info.viewportStartOffset)).coerceAtLeast(0)
                if (visible.toFloat() / item.size >= 0.6f) id else null
            }
        }.distinctUntilChanged().collectLatest { ids ->
            val candidate = ids.firstOrNull { id -> visibleItems.any { it.deliveryId == id && !it.isRead } }
            if (candidate != null) {
                delay(700)
                val info = listState.layoutInfo
                val stillVisible = info.visibleItemsInfo.any { item ->
                    item.key == candidate && item.size > 0 &&
                        (minOf(item.offset + item.size, info.viewportEndOffset) -
                            maxOf(item.offset, info.viewportStartOffset)).coerceAtLeast(0).toFloat() / item.size >= 0.6f
                }
                if (stillVisible && visibleItems.any { it.deliveryId == candidate && !it.isRead }) {
                    onMarkRead(candidate)
                }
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

    // Standalone inbox screens own their page scroll. AuthContent already owns the
    // authenticated screen scroll, so it opts out to avoid competing scroll parents.
    // The LazyColumn remains height-bounded inside this vertical scroll container.
    val pageScroll = if (scrollContainer) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().then(pageScroll)) {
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
                    enabled = state !is NativeInboxUiState.Loading &&
                        !(loaded?.isRefreshing == true),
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
                            DropdownMenuItem(
                                text = { Text("Sair") },
                                onClick = { menuExpanded = false; onLogout() },
                            )
                        }
                    }
                }
            }
        }

        when (state) {
            NativeInboxUiState.Hidden -> Unit
            NativeInboxUiState.Loading -> {
                CircularProgressIndicator(modifier = Modifier.testTag("inbox-loading"))
                Text("Carregando avisos…")
            }
            NativeInboxUiState.SessionExpired -> Text("Validando novamente sua sessão…")
            is NativeInboxUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                Button(onClick = onRefresh) { Text("Tentar novamente") }
            }
            is NativeInboxUiState.Loaded -> {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.announcementError?.let {
                    Text("Não foi possível atualizar seu aviso pessoal: $it", color = MaterialTheme.colorScheme.error)
                }
                state.brandingError?.let {
                    Text("Não foi possível carregar os dados da empresa: $it", color = MaterialTheme.colorScheme.error)
                }
                state.announcement?.let { announcement -> PersonalAnnouncementCard(announcement) }

                Button(
                    onClick = onCreateReferral,
                    enabled = !state.isCreatingReferral,
                    modifier = Modifier.fillMaxWidth().testTag("create-referral"),
                ) {
                    if (state.isCreatingReferral) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("🎁  INDIQUE E GANHE")
                    }
                }
                state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.messageActionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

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
                        Text(
                            "Toque na mensagem para marcar como lida automaticamente.",
                            style = MaterialTheme.typography.bodySmall,
                        )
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

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (filter == "unread") Button(onClick = { filter = "unread" }, modifier = Modifier.weight(1f)) {
                        Text("Não lidas (${state.unreadCount})")
                    } else OutlinedButton(onClick = {
                        if (filter != "unread") {
                            stableUnreadIds = allItems.filterNot { it.isRead }
                                .mapTo(linkedSetOf()) { it.deliveryId }
                            filter = "unread"
                        }
                    }, modifier = Modifier.weight(1f)) {
                        Text("Não lidas (${state.unreadCount})")
                    }
                    if (filter == "all") Button(onClick = { filter = "all" }, modifier = Modifier.weight(1f)) {
                        Text("Todas (${state.items.size})")
                    } else OutlinedButton(onClick = { filter = "all" }, modifier = Modifier.weight(1f)) {
                        Text("Todas (${state.items.size})")
                    }
                }

                if (visibleItems.isEmpty()) {
                    Text("Nenhuma mensagem para mostrar agora.", modifier = Modifier.testTag("inbox-empty"))
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).testTag("inbox-list"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(visibleItems, key = { it.deliveryId }) { item ->
                            InboxItemCard(item, onMarkRead, onSetFeedback)
                        }
                    }
                }
                if (state.isRefreshing) Text("Atualizando…")
                if (state.isMarkingAllRead) Text("Marcando todas as mensagens como lidas…")
                if (state.isClearingAll) Text("Apagando mensagens…")
                if (state.nextOffset != null) {
                    Button(onClick = onLoadMore, enabled = !state.isLoadingMore, modifier = Modifier.fillMaxWidth().testTag("inbox-load-more")) {
                        if (state.isLoadingMore) CircularProgressIndicator() else Text("Carregar mais avisos")
                    }
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Apagar todas as mensagens?") },
            text = { Text("Esta ação é permanente e não pode ser desfeita.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    onClearAll()
                }) { Text("Apagar tudo") }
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
