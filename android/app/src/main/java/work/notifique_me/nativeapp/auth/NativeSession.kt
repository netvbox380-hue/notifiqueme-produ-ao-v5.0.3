package work.notifique_me.nativeapp.auth

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64

/** Deliberately not a data class: generated toString must not expose credentials. */
internal class NativeSession(
    val accessToken: String,
    val refreshToken: String,
    val deviceToken: String?,
    val accessExpiresAtMs: Long,
    val logoutPending: Boolean = false,
    val installationId: String? = null,
    val installationRevoked: Boolean = false,
    val pendingRefreshAttemptId: String? = null,
    val cachedUserId: Long = 0L,
    val cachedName: String? = null,
    val cachedRole: String? = null,
    val cachedEmail: String? = null,
) {
    init {
        require(accessToken.length in 1..8192 && accessToken.matches(Regex("[A-Za-z0-9._~-]+")))
        require(isOpaqueToken(refreshToken))
        require(deviceToken == null || isOpaqueToken(deviceToken))
        require(accessExpiresAtMs > 0)
        require(installationId == null || runCatching { java.util.UUID.fromString(installationId).toString() == installationId }.getOrDefault(false))
        require(pendingRefreshAttemptId == null || isOpaqueToken(pendingRefreshAttemptId))
        require(cachedUserId >= 0L)
        require(cachedRole == null || cachedRole in ALLOWED_ROLES)
    }

    override fun toString() = "NativeSession(redacted)"

    companion object {
        private val secureRandom = SecureRandom()
        private val ALLOWED_ROLES = setOf("user", "admin", "owner", "reseller")

        fun generateOpaqueToken(): String {
            val bytes = ByteArray(32)
            secureRandom.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        internal fun isOpaqueToken(value: String): Boolean =
            value.length == 43 && value.matches(Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]"))
    }
}

internal object SessionCodec {
    fun encode(session: NativeSession): ByteArray {
        val buffer = ByteArrayOutputStream()
        val hasCachedProfile = session.cachedUserId > 0L && session.cachedRole != null
        DataOutputStream(buffer).use {
            it.writeByte(6)
            it.writeUTF(session.accessToken)
            it.writeUTF(session.refreshToken)
            it.writeBoolean(session.deviceToken != null)
            session.deviceToken?.let(it::writeUTF)
            it.writeLong(session.accessExpiresAtMs)
            it.writeBoolean(session.logoutPending)
            it.writeBoolean(session.installationId != null)
            session.installationId?.let(it::writeUTF)
            it.writeBoolean(session.installationRevoked)
            it.writeBoolean(session.pendingRefreshAttemptId != null)
            session.pendingRefreshAttemptId?.let(it::writeUTF)
            it.writeBoolean(hasCachedProfile)
            if (hasCachedProfile) {
                it.writeLong(session.cachedUserId)
                it.writeUTF((session.cachedName ?: "").take(254))
                it.writeUTF(session.cachedRole!!)
                it.writeUTF((session.cachedEmail ?: "").take(254))
            }
        }
        return buffer.toByteArray()
    }

    fun decode(bytes: ByteArray): NativeSession {
        require(bytes.size in 1..32768)
        return DataInputStream(ByteArrayInputStream(bytes)).use {
            val version = it.readUnsignedByte()
            require(version in 1..6)
            val access = it.readUTF()
            val refresh = it.readUTF()
            val device = if (it.readBoolean()) it.readUTF() else null
            val expires = it.readLong()
            val pending = version >= 2 && it.readBoolean()
            val installation = if (version >= 3 && it.readBoolean()) it.readUTF() else null
            val installationRevoked = version >= 4 && it.readBoolean()
            val pendingRefreshAttempt = if (version >= 5 && it.readBoolean()) it.readUTF() else null
            val hasCachedProfile = version >= 6 && it.readBoolean()
            val cachedUserId = if (hasCachedProfile) it.readLong() else 0L
            val cachedName = if (hasCachedProfile) it.readUTF().ifEmpty { null } else null
            val cachedRole = if (hasCachedProfile) it.readUTF().ifEmpty { null } else null
            val cachedEmail = if (hasCachedProfile) it.readUTF().ifEmpty { null } else null
            val result = NativeSession(
                access, refresh, device, expires, pending, installation, installationRevoked, pendingRefreshAttempt,
                cachedUserId, cachedName, cachedRole, cachedEmail,
            )
            require(it.read() == -1)
            result
        }
    }
}
