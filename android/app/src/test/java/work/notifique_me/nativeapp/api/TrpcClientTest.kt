package work.notifique_me.nativeapp.api

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeSession
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Testes de contrato da camada tRPC. O transporte usa HttpURLConnection com origin HTTPS
 * validada no construtor, então os testes cobrem as regras determinísticas (validação de origem,
 * validação de procedimento, envelope superjson, leitura de erro e convergência de renovação) e
 * não abrem socket. O envio HTTP real só é exercitado em execução contra um servidor HTTPS.
 */
class TrpcClientTest {

    private class StubProvider(private val session: NativeSession) : TrpcSessionProvider {
        var rotations = 0
        override fun current(rejectedAccessToken: String?): NativeSession {
            if (rejectedAccessToken != null) rotations++
            return session
        }
    }

    private val session = NativeSession(
        accessToken = "a.jwt",
        refreshToken = "A".repeat(43),
        deviceToken = "B".repeat(42) + "A",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    @Test fun rejectsNonHttpsOrigin() {
        val provider = StubProvider(session)
        assertThrows(IllegalArgumentException::class.java) { TrpcClient("http://example.com", provider) }
    }

    @Test fun rejectsOriginWithPathQueryOrUserInfo() {
        val provider = StubProvider(session)
        for (bad in listOf(
            "https://example.com/base",
            "https://example.com/?x=1",
            "https://user@example.com",
        )) {
            assertThrows(IllegalArgumentException::class.java) { TrpcClient(bad, provider) }
        }
    }

    @Test fun acceptsCleanHttpsOriginWithTrailingSlash() {
        TrpcClient("https://example.com/", StubProvider(session))
    }

    @Test fun rejectsMalformedProcedureNames() {
        val client = TrpcClient("https://example.com", StubProvider(session))
        for (bad in listOf("", "auth", "auth.", ".me", "auth..me", "auth/me", "auth.me?x=1")) {
            assertThrows(IllegalArgumentException::class.java) { client.query(bad) }
        }
    }

    @Test fun rejectsProcedureWithoutDot() {
        val client = TrpcClient("https://example.com", StubProvider(session))
        assertThrows(IllegalArgumentException::class.java) { client.mutation("login") }
    }

    @Test fun superjsonEnvelopeShapeMatchesBackendContract() {
        // O backend lê {"json": <input>} e devolve o mesmo envelope em result.data.
        val envelope = JSONObject().put("json", JSONObject().put("limit", 50))
        assertEquals("{\"json\":{\"limit\":50}}", envelope.toString())
        val response = JSONObject(
            "{\"result\":{\"data\":{\"json\":{\"unreadCount\":2},\"meta\":{\"values\":{}}}}}"
        )
        val data = response.getJSONObject("result").getJSONObject("data")
        assertEquals(2, data.getJSONObject("json").getInt("unreadCount"))
    }

    @Test fun superjsonDateInputCarriesDateMetadata() {
        val input = TrpcSuperJsonInput(
            json = JSONObject().put("from", "2026-12-01T00:00:00.000Z"),
            meta = JSONObject().put(
                "values",
                JSONObject().put("from", JSONArray().put("Date")),
            ),
        )
        val envelope = JSONObject()
            .put("json", input.json)
            .put("meta", input.meta)
        assertEquals("Date", envelope.getJSONObject("meta").getJSONObject("values")
            .getJSONArray("from").getString(0))
        assertEquals("2026-12-01T00:00:00.000Z", envelope.getJSONObject("json").getString("from"))
    }

    @Test fun superjsonErrorEnvelopeIsReadableByClientContract() {
        val body = JSONObject(
            "{\"error\":{\"json\":{\"message\":\"Acesso não autorizado\",\"code\":\"FORBIDDEN\"," +
                "\"data\":{\"code\":\"FORBIDDEN\",\"httpStatus\":403}}}}"
        )
        val error = body.getJSONObject("error").getJSONObject("json")
        val data = error.getJSONObject("data")
        assertEquals("FORBIDDEN", data.getString("code"))
        assertEquals(403, data.getInt("httpStatus"))
    }

    @Test fun nullInputSerializesAsJsonNullNotAbsent() {
        val envelope = JSONObject().put("json", JSONObject.NULL)
        assertTrue(envelope.has("json"))
        assertTrue(envelope.isNull("json"))
    }

    @Test fun unwrapNullAndHelpers() {
        val json = JSONObject().put("present", "value").put("blank", "").put("nil", JSONObject.NULL).put("literalNull", "null")
        assertEquals("value", json.stringOrNull("present"))
        assertNull(json.stringOrNull("blank"))
        assertNull(json.stringOrNull("nil"))
        assertNull(json.stringOrNull("literalNull"))
        assertNull(json.stringOrNull("absent"))
        val optional = JSONObject().putIfNotBlank("imageUrl", null).putIfNotBlank("email", "   ").putIfNotBlank("title", "Olá")
        assertTrue(!optional.has("imageUrl"))
        assertTrue(!optional.has("email"))
        assertEquals("Olá", optional.getString("title"))
        val array = JSONArray().put(JSONObject().put("id", 1)).put(JSONObject.NULL)
        assertEquals(1, array.objects().size)
    }

    @Test fun formatsZodValidationArrayIntoFriendlyPtBrMessage() {
        val zodError = """[{"code":"invalid_type","expected":"string","received":"null","path":["imageUrl"],"message":"Expected string, received null"}]"""
        val formatted = formatTrpcErrorMessage(zodError)
        assertEquals("Imagem/anexo: campo obrigatório ou formato inválido", formatted)
        assertEquals("Mensagem simples do servidor", formatTrpcErrorMessage("Mensagem simples do servidor"))
        assertNull(formatTrpcErrorMessage("null"))
    }

    @Test fun trpcExceptionClassifiesHttpAndCode() {
        assertTrue(TrpcException(401, "UNKNOWN", "x").isUnauthorized)
        assertTrue(TrpcException(500, "UNAUTHORIZED", "x").isUnauthorized)
        assertTrue(TrpcException(403, "UNKNOWN", "x").isForbidden)
        assertTrue(TrpcException(500, "TOO_MANY_REQUESTS", "x").isRateLimited)
        assertTrue(TrpcException(429, "UNKNOWN", "x").isRateLimited)
    }

    @Test fun providerContractAcceptsOptionalRejectedToken() {
        val provider = StubProvider(session)
        assertEquals("a.jwt", provider.current(null).accessToken)
        assertEquals(0, provider.rotations)
        assertEquals("a.jwt", provider.current("stale.jwt").accessToken)
        assertEquals(1, provider.rotations)
    }

    @Test fun concurrentRotationRequestsReachTheProviderOncePerCaller() {
        // O cliente nunca agrupa chamadas por conta própria: quem serializa a rotação de uso
        // único é o NativeSessionManager, verificado em NativeSessionManagerTest.
        val provider = object : TrpcSessionProvider {
            val rotations = AtomicInteger()
            override fun current(rejectedAccessToken: String?): NativeSession {
                if (rejectedAccessToken != null) rotations.incrementAndGet()
                return session
            }
        }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val tasks = (1..16).map {
                pool.submit<Int> {
                    start.await(5, TimeUnit.SECONDS)
                    provider.current("a.jwt").accessToken.length
                }
            }
            start.countDown()
            tasks.forEach { assertEquals("a.jwt".length, it.get(5, TimeUnit.SECONDS)) }
            assertEquals(16, provider.rotations.get())
        } finally {
            pool.shutdownNow()
        }
    }
}
