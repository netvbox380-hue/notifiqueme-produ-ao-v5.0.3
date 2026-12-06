package work.notifique_me.nativeapp.auth

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Deliberately not a data class: generated toString must not expose credentials. */
internal class NativeSession(
    val accessToken: String,
    val refreshToken: String,
    val deviceToken: String?,
    val accessExpiresAtMs: Long,
    val logoutPending: Boolean = false,
) {
    init {
        require(accessToken.length in 1..8192 && accessToken.matches(Regex("[A-Za-z0-9._~-]+")))
        require(isOpaqueToken(refreshToken))
        require(deviceToken == null || isOpaqueToken(deviceToken))
        require(accessExpiresAtMs > 0)
    }

    override fun toString() = "NativeSession(redacted)"

    companion object {
        private fun isOpaqueToken(value: String): Boolean =
            value.length == 43 && value.matches(Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]"))
    }
}

internal object SessionCodec {
    fun encode(session: NativeSession): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use {
            it.writeByte(2)
            it.writeUTF(session.accessToken)
            it.writeUTF(session.refreshToken)
            it.writeBoolean(session.deviceToken != null)
            session.deviceToken?.let(it::writeUTF)
            it.writeLong(session.accessExpiresAtMs)
            it.writeBoolean(session.logoutPending)
        }
        return buffer.toByteArray()
    }

    fun decode(bytes: ByteArray): NativeSession {
        require(bytes.size in 1..32768)
        return DataInputStream(ByteArrayInputStream(bytes)).use {
            val version = it.readUnsignedByte()
            require(version == 1 || version == 2)
            val result = NativeSession(it.readUTF(), it.readUTF(), if (it.readBoolean()) it.readUTF() else null, it.readLong(), version == 2 && it.readBoolean())
            require(it.read() == -1)
            result
        }
    }
}
