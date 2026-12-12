package work.notifique_me.nativeapp.auth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.api.TrpcSuperJsonInput
import java.time.Instant

class NativeSchedulesContractTest {
    @Test fun parsesLocalDateTimeAsAnInstantWithoutChangingDateContract() {
        val value = nativeScheduleInstant("2026-12-12T14:30")
        assertEquals(Instant.parse("2026-12-12T14:30:00Z"), Instant.parse(value))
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
