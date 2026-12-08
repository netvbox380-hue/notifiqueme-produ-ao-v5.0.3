package work.notifique_me.nativeapp.auth

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

class SessionCipherTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val session = NativeSession("header.payload.signature", "A".repeat(43), "B".repeat(42) + "A", 123456789L)

    @Test fun roundTripAndFreshIv() {
        val cipher = SessionCipher(key())
        val plain = SessionCodec.encode(session)
        val first = cipher.encrypt(plain)
        val second = cipher.encrypt(plain)
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        val decoded = SessionCodec.decode(cipher.decrypt(first))
        assertEquals(session.accessToken, decoded.accessToken)
        assertEquals(session.refreshToken, decoded.refreshToken)
        assertEquals(session.deviceToken, decoded.deviceToken)
        assertEquals(session.accessExpiresAtMs, decoded.accessExpiresAtMs)
        assertFalse(decoded.toString().contains(session.refreshToken))
    }

    @Test fun codecV4PersistsRevocationAndReadsLegacyV3WithoutIt() {
        val revoked = NativeSession(session.accessToken, session.refreshToken, session.deviceToken,
            session.accessExpiresAtMs, installationId = null, installationRevoked = true)
        val decoded = SessionCodec.decode(SessionCodec.encode(revoked))
        assertTrue(decoded.installationRevoked)
        assertNull(decoded.installationId)

        val legacy = java.io.ByteArrayOutputStream().also { bytes ->
            java.io.DataOutputStream(bytes).use { out ->
                out.writeByte(3)
                out.writeUTF(session.accessToken)
                out.writeUTF(session.refreshToken)
                out.writeBoolean(session.deviceToken != null)
                session.deviceToken?.let(out::writeUTF)
                out.writeLong(session.accessExpiresAtMs)
                out.writeBoolean(false)
                out.writeBoolean(false)
            }
        }.toByteArray()
        val migrated = SessionCodec.decode(legacy)
        assertFalse(migrated.installationRevoked)
        assertEquals(session.refreshToken, migrated.refreshToken)
    }

    @Test fun tamperingAndWrongKeyRejected() {
        val cipher = SessionCipher(key())
        val sealed = cipher.encrypt(SessionCodec.encode(session))
        val changed = sealed.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { cipher.decrypt(changed) }
        assertThrows(Exception::class.java) { SessionCipher(key()).decrypt(sealed) }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(sealed.copyOf(10)) }
    }

    @Test fun invalidCredentialsAndTrailingDataRejected() {
        assertThrows(IllegalArgumentException::class.java) { NativeSession("jwt", "x", null, 1) }
        assertThrows(IllegalArgumentException::class.java) { SessionCodec.decode(SessionCodec.encode(session) + byteArrayOf(0)) }
    }
}
