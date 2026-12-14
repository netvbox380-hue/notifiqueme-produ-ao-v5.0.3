package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.api.TrpcSuperJsonInput
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class NativeSchedulesContractTest {
    @Test fun parsesLocalDateTimeAsAnInstantWithoutChangingDateContract() {
        val value = nativeScheduleInstant("2026-12-12T14:30")
        val expected = LocalDateTime.of(2026, 12, 12, 14, 30).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals(expected, Instant.parse(value))
    }

    @Test fun roundTripsUtcIsoThroughLocalEditorWithoutTimezoneDrift() {
        val originalUtc = "2026-12-12T17:30:00Z"
        val localEditorText = nativeScheduleLocalInput(originalUtc)
        val resubmittedUtc = nativeScheduleInstant(localEditorText)
        assertEquals(Instant.parse(originalUtc), Instant.parse(resubmittedUtc))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedLocalDateTime() {
        nativeScheduleInstant("12/12/2026 14:30")
    }

    @Test fun dateInputUsesSuperJsonDateMeta() {
        val input = TrpcSuperJsonInput(
            JSONObject().put("scheduledFor", "2026-12-12T17:30:00Z"),
            JSONObject().put("values", JSONObject().put("scheduledFor", org.json.JSONArray().put("Date"))),
        )
        assertEquals("Date", input.meta.getJSONObject("values").getJSONArray("scheduledFor").getString(0))
        assertTrue(input.json is JSONObject)
    }
}
