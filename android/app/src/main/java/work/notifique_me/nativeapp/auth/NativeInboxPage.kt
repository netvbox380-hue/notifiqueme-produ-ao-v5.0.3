package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import java.util.Date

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
)

internal data class NativeInboxPage(
    val items: List<NativeInboxItem>,
    val unreadCount: Int,
    val nextBeforeDeliveryId: Long?,
) {
    companion object {
        fun parse(json: JSONObject): NativeInboxPage {
            val data = json.getJSONArray("data")
            require(data.length() <= 100)
            val items = (0 until data.length()).map { index ->
                val row = data.getJSONObject(index)
                val deliveryId = row.getLong("deliveryId")
                val notificationId = row.getLong("notificationId")
                val title = row.getString("title")
                val content = row.getString("content")
                val priority = row.getString("priority")
                val createdAt = parseDate(row.getString("createdAt"))
                val readAt = if (row.isNull("readAt")) null else parseDate(row.getString("readAt"))
                require(deliveryId > 0 && notificationId > 0)
                require(title.length <= 255 && content.length <= 100_000)
                require(priority in setOf("low", "normal", "high", "urgent"))
                NativeInboxItem(deliveryId, notificationId, title, content,
                    row.optString("imageUrl").takeUnless { row.isNull("imageUrl") || it == "null" || it.isBlank() },
                    priority, createdAt, row.getBoolean("isRead"), readAt)
            }
            val unread = json.getInt("unreadCount")
            require(unread >= 0)
            val cursor = if (json.isNull("nextBeforeDeliveryId")) null else json.getLong("nextBeforeDeliveryId")
            require(cursor == null || cursor > 0)
            return NativeInboxPage(items, unread, cursor)
        }

        private fun parseDate(value: String): Date {
            // PostgreSQL/JSON timestamps are ISO-8601; normalize UTC when no zone is supplied.
            val normalized = if (value.endsWith("Z") || Regex("[+-][0-9]{2}:[0-9]{2}$").containsMatchIn(value)) value else "${value}Z"
            return java.time.Instant.parse(normalized).let(::Date.from)
        }
    }
}
