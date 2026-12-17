package work.notifique_me.nativeapp.auth

import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

internal data class NativeInboxFeedbackOption(
    val key: String,
    val label: String,
    val emoji: String,
)

internal val NATIVE_LEGACY_FEEDBACK_OPTIONS = listOf(
    NativeInboxFeedbackOption("liked", "Gostei", "👍"),
    NativeInboxFeedbackOption("disliked", "Não gostei", "👎"),
    NativeInboxFeedbackOption("renew", "Vou renovar", "🔁"),
    NativeInboxFeedbackOption("no_renew", "Não vou renovar", "⛔"),
    NativeInboxFeedbackOption("problem", "Tive problema", "⚠️"),
)

/** Authenticated inbox data. Never constructed from an FCM payload. */
internal data class NativeInboxItem(
    val deliveryId: Long,
    val notificationId: Long,
    val title: String,
    val content: String,
    val imageUrl: String?,
    val priority: String,
    val createdAt: Date,
    val isRead: Boolean,
    val readAt: Date?,
    val feedback: String? = null,
    val feedbackAt: Date? = null,
    val feedbackSegment: String? = null,
    val feedbackOptions: List<NativeInboxFeedbackOption> = emptyList(),
    val attachmentCount: Int = 0,
)

internal data class NativeInboxAttachment(
    val id: Long,
    val filename: String,
    val mediaUrl: String?,
)

internal data class NativeInboxPage(
    val items: List<NativeInboxItem>,
    val unreadCount: Int,
    val nextBeforeDeliveryId: Long?,
    val nextOffset: Int? = null,
) {
    companion object {
        fun parse(json: JSONObject): NativeInboxPage {
            val data = json.getJSONArray("data")
            require(data.length() <= 100)
            val items = (0 until data.length()).map { index -> parseRow(data.getJSONObject(index)) }
            val unread = json.getInt("unreadCount")
            require(unread >= 0)
            val cursor = if (json.isNull("nextBeforeDeliveryId")) null else json.getLong("nextBeforeDeliveryId")
            require(cursor == null || cursor > 0)
            return NativeInboxPage(items, unread, cursor)
        }

        /** Parses the same inbox/count procedures used by the PWA, including feedback metadata. */
        fun parseTrpc(inbox: JSONObject, count: JSONObject, limit: Int, offset: Int): NativeInboxPage {
            require(limit in 1..200 && offset >= 0)
            val data = inbox.getJSONArray("data")
            require(data.length() <= limit)
            val items = (0 until data.length()).map { index -> parseRow(data.getJSONObject(index)) }
            val unread = count.getInt("count")
            require(unread >= 0)
            val nextOffset = if (data.length() == limit) offset + data.length() else null
            return NativeInboxPage(items, unread, null, nextOffset)
        }

        private fun parseRow(row: JSONObject): NativeInboxItem {
            val deliveryId = row.getLong("deliveryId")
            val notificationId = row.getLong("notificationId")
            val title = row.getString("title")
            val content = row.getString("content")
            val priority = row.getString("priority")
            val createdAt = parseDate(row.getString("createdAt"))
            val readAt = if (row.isNull("readAt")) null else parseDate(row.getString("readAt"))
            val feedbackAt = if (row.isNull("feedbackAt")) null else parseDate(row.getString("feedbackAt"))
            val optionsJson = row.optJSONArray("feedbackOptions") ?: JSONArray()
            val options = (0 until optionsJson.length()).mapNotNull { index ->
                val option = optionsJson.optJSONObject(index) ?: return@mapNotNull null
                val key = option.optString("key").takeIf { it.matches(Regex("^[a-z0-9_]{1,80}$")) }
                    ?: return@mapNotNull null
                NativeInboxFeedbackOption(
                    key = key,
                    label = option.optString("label").takeIf { it.isNotBlank() } ?: key,
                    emoji = option.optString("emoji").takeIf { it.isNotBlank() } ?: "💬",
                )
            }
            require(deliveryId > 0 && notificationId > 0)
            require(title.length <= 255 && content.length <= 100_000)
            require(priority in setOf("normal", "important", "urgent"))
            val feedback = row.optString("feedback").takeUnless {
                row.isNull("feedback") || it.isBlank() || it == "null"
            }
            val attachmentsArray = row.optJSONArray("attachments")
            val attachmentsCount = attachmentsArray?.length()
                ?: row.optInt("attachmentCount", 0)
            val directImageUrl = row.optString("imageUrl").takeUnless {
                row.isNull("imageUrl") || it == "null" || it.isBlank()
            }
            val firstAttachmentMedia = if (directImageUrl == null && attachmentsArray != null && attachmentsArray.length() > 0) {
                val first = attachmentsArray.optJSONObject(0)
                first?.optString("fileKey")?.takeUnless { first.isNull("fileKey") || it.isBlank() || it == "null" }
                    ?: first?.optString("url")?.takeUnless { first.isNull("url") || it.isBlank() || it == "null" }
            } else null
            return NativeInboxItem(
                deliveryId = deliveryId,
                notificationId = notificationId,
                title = title,
                content = content,
                imageUrl = directImageUrl ?: firstAttachmentMedia,
                priority = priority,
                createdAt = createdAt,
                isRead = row.getBoolean("isRead"),
                readAt = readAt,
                feedback = feedback,
                feedbackAt = feedbackAt,
                feedbackSegment = row.optString("feedbackSegment").takeUnless {
                    row.isNull("feedbackSegment") || it.isBlank() || it == "null"
                },
                feedbackOptions = options,
                attachmentCount = attachmentsCount,
            )
        }

        private fun parseDate(value: String): Date {
            val normalized = if (value.endsWith("Z") || Regex("[+-][0-9]{2}:[0-9]{2}$").containsMatchIn(value)) value else "${value}Z"
            return Date.from(java.time.Instant.parse(normalized))
        }
    }
}
