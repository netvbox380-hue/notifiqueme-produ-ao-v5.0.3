package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeInboxPageTest {
    @Test fun parsesAuthenticatedInboxPage() {
        val page = NativeInboxPage.parse(JSONObject("""{
          "data":[{"deliveryId":9,"notificationId":4,"title":"Aviso","content":"Conteúdo",
          "imageUrl":null,"priority":"important","createdAt":"2026-12-07T12:00:00.000Z",
          "isRead":false,"readAt":null}],
          "unreadCount":1,"nextBeforeDeliveryId":9
        }"""))
        assertEquals(1, page.items.size)
        assertEquals(9L, page.items.single().deliveryId)
        assertEquals("Conteúdo", page.items.single().content)
        assertFalse(page.items.single().isRead)
        assertEquals(1, page.unreadCount)
        assertEquals(9L, page.nextBeforeDeliveryId)
    }

    @Test fun parsesSharedTrpcInboxFeedbackContractAndOffsetPagination() {
        val inbox = JSONObject("""{
          "data":[{
            "deliveryId":12,"notificationId":7,"title":"Aviso","content":"Conteúdo",
            "imageUrl":null,"priority":"important","createdAt":"2026-12-10T12:00:00.000Z",
            "isRead":false,"readAt":null,"feedback":null,"feedbackAt":null,
            "feedbackSegment":"streaming",
            "feedbackOptions":[
              {"key":"liked","label":"Gostei","emoji":"👍"},
              {"key":"problem","label":"Tive problema","emoji":"⚠️"}
            ]
          }]
        }""")
        val page = NativeInboxPage.parseTrpc(inbox, JSONObject("""{"count":3}"""), limit = 20, offset = 0)
        assertEquals(1, page.items.size)
        assertEquals(3, page.unreadCount)
        assertNull(page.nextOffset)
        assertEquals("streaming", page.items.single().feedbackSegment)
        assertEquals(listOf("liked", "problem"), page.items.single().feedbackOptions.map { it.key })
    }

    @Test fun advancesOffsetByTwentyForAFullInboxPage() {
        val rows = org.json.JSONArray()
        (1L..20L).forEach { id ->
            rows.put(JSONObject()
                .put("deliveryId", id)
                .put("notificationId", id + 100)
                .put("title", "Aviso $id")
                .put("content", "Conteúdo")
                .put("priority", "normal")
                .put("createdAt", "2026-12-10T12:00:00.000Z")
                .put("isRead", false)
                .put("readAt", JSONObject.NULL))
        }

        val page = NativeInboxPage.parseTrpc(
            JSONObject().put("data", rows),
            JSONObject().put("count", 20),
            limit = 20,
            offset = 20,
        )

        assertEquals(20, page.items.size)
        assertEquals(40, page.nextOffset)
    }

    @Test fun acceptsMaximumSupportedNotificationContentLargerThanAuthResponseBudget() {
        val content = "x".repeat(90_000)
        val json = JSONObject().put("data", org.json.JSONArray().put(JSONObject()
            .put("deliveryId", 1).put("notificationId", 1).put("title", "Aviso")
            .put("content", content).put("priority", "normal")
            .put("createdAt", "2026-12-08T12:00:00Z").put("isRead", false).put("readAt", JSONObject.NULL)))
            .put("unreadCount", 1).put("nextBeforeDeliveryId", JSONObject.NULL)
        assertEquals(90_000, NativeInboxPage.parse(json).items.single().content.length)
    }

    @Test fun rejectsInvalidOrOversizedResponse() {
        assertThrows(IllegalArgumentException::class.java) {
            NativeInboxPage.parse(JSONObject("""{"data":[],"unreadCount":-1,"nextBeforeDeliveryId":null}"""))
        }
        assertThrows(Exception::class.java) {
            NativeInboxPage.parse(JSONObject("""{"data":[{"deliveryId":0}],"unreadCount":0,"nextBeforeDeliveryId":null}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeInboxPage.parse(JSONObject("""{"data":[{"deliveryId":1,"notificationId":1,"title":"x","content":"x","priority":"critical","createdAt":"2026-12-07T12:00:00Z","isRead":false,"readAt":null}],"unreadCount":0,"nextBeforeDeliveryId":null}"""))
        }
    }
}
