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
    val installationId: String? = null,
    val installationRevoked: Boolean = false,
) {
    init {
        require(accessToken.length in 1..8192 && accessToken.matches(Regex("[A-Za-z0-9._~-]+")))
        require(isOpaqueToken(refreshToken))
        require(deviceToken == null || isOpaqueToken(deviceToken))
        require(accessExpiresAtMs > 0)
        require(installationId == null || runCatching { java.util.UUID.fromString(installationId).toString() == installationId }.getOrDefault(false))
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
            it.writeByte(4)
            it.writeUTF(session.accessToken)
            it.writeUTF(session.refreshToken)
            it.writeBoolean(session.deviceToken != null)
            session.deviceToken?.let(it::writeUTF)
            it.writeLong(session.accessExpiresAtMs)
            it.writeBoolean(session.logoutPending)
            it.writeBoolean(session.installationId != null)
            session.installationId?.let(it::writeUTF)
            it.writeBoolean(session.installationRevoked)
        }
        return buffer.toByteArray()
    }

    fun decode(bytes: ByteArray): NativeSession {
        require(bytes.size in 1..32768)
        return DataInputStream(ByteArrayInputStream(bytes)).use {
            val version = it.readUnsignedByte()
            require(version in 1..4)
            val access = it.readUTF()
            val refresh = it.readUTF()
            val device = if (it.readBoolean()) it.readUTF() else null
            val expires = it.readLong()
            val pending = version >= 2 && it.readBoolean()
            val installation = if (version >= 3 && it.readBoolean()) it.readUTF() else null
            val installationRevoked = version >= 4 && it.readBoolean()
            val result = NativeSession(access, refresh, device, expires, pending, installation, installationRevoked)
            require(it.read() == -1)
            result
        }
    }
}
