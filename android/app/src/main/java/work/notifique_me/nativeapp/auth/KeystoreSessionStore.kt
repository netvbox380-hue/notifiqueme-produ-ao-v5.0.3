package work.notifique_me.nativeapp.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

internal interface SessionStore {
    fun read(): NativeSession?
    fun write(session: NativeSession)
    fun clear()
}

/** One process-wide serialized vault. Call only from an IO dispatcher. */
internal class KeystoreSessionStore(context: Context) : SessionStore {
    private val sessionFile = File(context.applicationContext.noBackupFilesDir, "native-session.enc")
    private val file = AtomicFile(sessionFile)
    private fun hasPersistedFile() = sessionFile.exists() || File(sessionFile.path + ".bak").exists()

    override fun read(): NativeSession? = synchronized(LOCK) {
        if (!hasPersistedFile()) return@synchronized null
        // An absent key with existing ciphertext is not a new installation.
        val key = keyStore().getKey(ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("Session key unavailable")
        val encrypted = file.openRead().use {
            val buffer = ByteArray(32800)
            var count = 0
            while (count < buffer.size) {
                val n = it.read(buffer, count, buffer.size - count)
                if (n < 0) break
                count += n
            }
            require(count < buffer.size)
            buffer.copyOf(count)
        }
        val plain = SessionCipher(key).decrypt(encrypted)
        try { SessionCodec.decode(plain) } finally { plain.fill(0) }
    }

    override fun write(session: NativeSession) = synchronized(LOCK) {
        val ks = keyStore()
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing == null && hasPersistedFile()) throw IllegalStateException("Session key unavailable")
        val key = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
        val plain = SessionCodec.encode(session)
        val encrypted = try { SessionCipher(key).encrypt(plain) } finally { plain.fill(0) }
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        // AtomicFile may log a failed rename instead of throwing; verify persisted contents.
        check(file.readFully().contentEquals(encrypted)) { "Session persistence failed" }
    }

    override fun clear() = synchronized(LOCK) {
        // Destroy the key before deleting the ciphertext. A failed deletion cannot restore access.
        val ks = keyStore()
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        check(!ks.containsAlias(ALIAS)) { "Session key deletion failed" }
        file.delete()
        check(!hasPersistedFile() && !File(sessionFile.path + ".new").exists()) { "Session file deletion failed" }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    companion object {
        private const val ALIAS = "notifique-me.native.session.aes.v1"
        private val LOCK = Any()
    }
}
