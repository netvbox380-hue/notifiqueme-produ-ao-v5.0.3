package work.notifique_me.nativeapp

import work.notifique_me.nativeapp.auth.NativeSentMessage
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Conversation rail of the PWA (`client/src/pages/Notifications.tsx`, `threads` useMemo).
 *
 * The PWA groups the outbox into one thread per single recipient, per single group and
 * one "campaign" thread per multi-group/direct notification. This file reproduces that
 * rule with the fields returned by `notifications.list`, so the native screen and the
 * PWA show the same rail for the same data. The server remains the authority for scope.
 */
internal enum class NativeThreadType(val label: String) {
    User("usuário"),
    Group("grupo"),
    Campaign("campanha"),
}

internal data class NativeThread(
    val key: String,
    val type: NativeThreadType,
    val title: String,
    val subtitle: String?,
    val lastTitle: String,
    val lastBody: String,
    val lastAt: String?,
    val delivered: Int,
    val read: Int,
    val failed: Int,
    val images: Int,
    val videos: Int,
    val files: Int,
    val items: List<NativeSentMessage>,
) {
    val mediaCount: Int get() = images + videos + files

    /** Last message of the thread, used by the detail pane. */
    val primary: NativeSentMessage? get() = items.firstOrNull()

    companion object {
        fun initials(title: String): String {
            val words = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.isEmpty()) return "?"
            if (words.size == 1) return words.first().take(2).uppercase()
            return (words.first().take(1) + words.last().take(1)).uppercase()
        }
    }
}

internal fun nativeThreads(messages: List<NativeSentMessage>): List<NativeThread> {
    val sorted = messages.sortedByDescending { nativeTime(it.createdAt) }
    val byKey = LinkedHashMap<String, NativeThread>()
    for (message in sorted) {
        val meta = nativeThreadMeta(message)
        val existing = byKey[meta.key]
        if (existing == null) {
            byKey[meta.key] = NativeThread(
                key = meta.key,
                type = meta.type,
                title = meta.title,
                subtitle = meta.subtitle,
                lastTitle = message.title,
                lastBody = message.content,
                lastAt = message.createdAt,
                delivered = message.delivered,
                read = message.read,
                failed = message.failed,
                images = message.images,
                videos = message.videos,
                files = message.files,
                items = listOf(message),
            )
        } else {
            byKey[meta.key] = existing.copy(
                lastTitle = if (nativeTime(message.createdAt) > nativeTime(existing.lastAt)) message.title else existing.lastTitle,
                lastBody = if (nativeTime(message.createdAt) > nativeTime(existing.lastAt)) message.content else existing.lastBody,
                lastAt = if (nativeTime(message.createdAt) > nativeTime(existing.lastAt)) message.createdAt else existing.lastAt,
                delivered = message.delivered,
                read = message.read,
                failed = message.failed,
                images = existing.images + message.images,
                videos = existing.videos + message.videos,
                files = existing.files + message.files,
                items = existing.items + message,
            )
        }
    }
    return byKey.values.sortedByDescending { nativeTime(it.lastAt) }
}

private data class NativeThreadMeta(val key: String, val type: NativeThreadType, val title: String, val subtitle: String?)

private fun nativeThreadMeta(message: NativeSentMessage): NativeThreadMeta {
    val recipientId = message.singleRecipientId
    if (recipientId != null) {
        val name = message.singleRecipientName?.trim().orEmpty()
        return NativeThreadMeta(
            key = "user:$recipientId",
            type = NativeThreadType.User,
            title = name.ifBlank { "Usuário #$recipientId" },
            subtitle = null,
        )
    }
    if (message.groupNames.size == 1 && message.targetIds.size == 1) {
        return NativeThreadMeta(
            key = "group:${message.targetIds.first()}",
            type = NativeThreadType.Group,
            title = message.groupNames.first().ifBlank { "Grupo #${message.targetIds.first()}" },
            subtitle = null,
        )
    }
    if (message.groupNames.size >= 2) {
        val subtitle = message.groupNames.take(3).joinToString(", ") +
            if (message.groupNames.size > 3) " +${message.groupNames.size - 3}" else ""
        return NativeThreadMeta(
            key = "campaign:${message.id}",
            type = NativeThreadType.Campaign,
            title = "Campanha (${message.groupNames.size} grupos)",
            subtitle = subtitle,
        )
    }
    return NativeThreadMeta(
        key = "campaign:${message.id}",
        type = NativeThreadType.Campaign,
        title = message.recipientLabel.ifBlank { "Todos os usuários" },
        subtitle = message.targetType?.takeIf { it.isNotBlank() },
    )
}

internal fun nativeTime(value: String?): Long {
    if (value.isNullOrBlank()) return 0L
    return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        .recoverCatching { Instant.parse(value).toEpochMilli() }
        .getOrDefault(0L)
}
