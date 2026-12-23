package work.notifique_me.nativeapp.auth

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.NativeMediaClient
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.objects
import work.notifique_me.nativeapp.api.stringOrNull
import java.io.IOException

internal data class NativePersonalSticker(
    val id: Long,
    val tenantId: Long,
    val userId: Long,
    val fileId: Long,
    val name: String,
    val category: String,
    val fileKey: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val fileSize: Long,
    val hasTransparency: Boolean,
    val sourcePlatform: String,
    val mediaUrl: String,
)

internal data class NativeStickersUiState(
    val loading: Boolean = false,
    val busy: Boolean = false,
    val stickers: List<NativePersonalSticker> = emptyList(),
    val bytesByFileKey: Map<String, ByteArray> = emptyMap(),
    val error: String? = null,
    val statusMessage: String? = null,
)

/**
 * Synced Personal Sticker Collection for Android Native.
 * Backed by the existing backend `stickers.*` tRPC procedures and private `/api/media` proxy.
 * Respects strict user + tenant isolation; cleared completely on logout or account switch.
 */
internal class NativeStickersViewModel(application: Application) : AndroidViewModel(application) {
    private val apiOrigin = BuildConfig.API_ORIGIN
    private val manager = apiOrigin.takeIf { it.isNotBlank() }?.let {
        NativeSessionManager(NativeAuthApi(it), KeystoreSessionStore(application))
    }

    private val mutableState = MutableStateFlow(NativeStickersUiState())
    val state = mutableState.asStateFlow()

    private var generation = 0
    private var ownerTenantId: Long? = null
    private val inFlightDownloads = mutableSetOf<String>()

    fun clear() {
        generation++
        ownerTenantId = null
        inFlightDownloads.clear()
        mutableState.value = NativeStickersUiState()
    }

    fun refresh(tenantId: Long? = ownerTenantId) {
        val tenantChanged = tenantId != ownerTenantId
        ownerTenantId = tenantId
        val mgr = manager ?: return
        val req = ++generation
        if (tenantChanged) {
            inFlightDownloads.clear()
            mutableState.value = NativeStickersUiState(loading = true)
        } else {
            mutableState.value = mutableState.value.copy(loading = true, error = null)
        }
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val input = if (tenantId != null) JSONObject().put("tenantId", tenantId) else null
                    val raw = client.query("stickers.list", input) as? JSONObject
                    parseStickers(raw)
                }
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(loading = false, stickers = items, error = null)
                    items.forEach { ensureStickerBytes(it.fileKey) }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(loading = false, error = friendlyMessage(err))
                }
            }
        }
    }

    fun ensureStickerBytes(fileKey: String) {
        val mgr = manager ?: return
        if (mutableState.value.bytesByFileKey.containsKey(fileKey)) return
        if (!inFlightDownloads.add(fileKey)) return
        val req = generation
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    NativeMediaClient(apiOrigin, ManagedTrpcSessions(mgr)).downloadImage(fileKey)
                }
                if (req == generation) {
                    val updated = mutableState.value.bytesByFileKey.toMutableMap()
                    updated[fileKey] = bytes
                    mutableState.value = mutableState.value.copy(bytesByFileKey = updated)
                }
            } catch (_: Exception) {
                // Individual thumbnail fetch failure stays isolated without breaking the collection.
            } finally {
                inFlightDownloads.remove(fileKey)
            }
        }
    }

    fun createSticker(
        name: String,
        category: String,
        mimeType: String,
        bytes: ByteArray,
        hasTransparency: Boolean,
        tenantId: Long? = ownerTenantId,
        onComplete: ((Result<NativePersonalSticker>) -> Unit)? = null,
    ) {
        val mgr = manager ?: run {
            onComplete?.invoke(Result.failure(IllegalStateException("Servidor não configurado.")))
            return
        }
        val req = generation
        mutableState.value = mutableState.value.copy(busy = true, error = null, statusMessage = null)
        viewModelScope.launch {
            try {
                val created = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val input = JSONObject()
                        .put("name", name.trim().ifBlank { "Figurinha" })
                        .put("category", category.trim().ifBlank { "geral" })
                        .put("mimeType", mimeType)
                        .put("fileData", "data:$mimeType;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}")
                        .put("hasTransparency", hasTransparency)
                        .put("sourcePlatform", "android")
                    if (tenantId != null) input.put("tenantId", tenantId)
                    val res = client.mutation("stickers.create", input) as JSONObject
                    parseSticker(res.getJSONObject("sticker"))
                }
                if (req == generation) {
                    val updatedMap = mutableState.value.bytesByFileKey.toMutableMap()
                    updatedMap[created.fileKey] = bytes.copyOf()
                    mutableState.value = mutableState.value.copy(
                        busy = false,
                        stickers = listOf(created) + mutableState.value.stickers.filterNot { it.id == created.id },
                        bytesByFileKey = updatedMap,
                        statusMessage = "Figurinha salva na sua coleção pessoal!",
                    )
                    onComplete?.invoke(Result.success(created))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                if (req == generation) {
                    val msg = friendlyMessage(err)
                    mutableState.value = mutableState.value.copy(busy = false, error = msg)
                    onComplete?.invoke(Result.failure(Exception(msg, err)))
                }
            }
        }
    }

    fun renameSticker(id: Long, newName: String, category: String? = null) {
        val mgr = manager ?: return
        val req = generation
        mutableState.value = mutableState.value.copy(busy = true, error = null, statusMessage = null)
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val input = JSONObject().put("id", id).put("name", newName.trim())
                    if (!category.isNullOrBlank()) input.put("category", category.trim())
                    val res = client.mutation("stickers.update", input) as JSONObject
                    parseSticker(res.getJSONObject("sticker"))
                }
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(
                        busy = false,
                        stickers = mutableState.value.stickers.map { if (it.id == updated.id) updated else it },
                        statusMessage = "Figurinha renomeada",
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(busy = false, error = friendlyMessage(err))
                }
            }
        }
    }

    fun deleteSticker(id: Long) {
        val mgr = manager ?: return
        val req = generation
        mutableState.value = mutableState.value.copy(busy = true, error = null, statusMessage = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    client.mutation("stickers.delete", JSONObject().put("id", id))
                }
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(
                        busy = false,
                        stickers = mutableState.value.stickers.filterNot { it.id == id },
                        statusMessage = "Figurinha removida da coleção",
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(busy = false, error = friendlyMessage(err))
                }
            }
        }
    }

    fun prepareAttachment(
        sticker: NativePersonalSticker,
        tenantId: Long? = ownerTenantId,
        onPrepared: (Result<NativeAdminAttachment>) -> Unit,
    ) {
        val mgr = manager ?: run {
            onPrepared(Result.failure(IllegalStateException("Servidor não configurado.")))
            return
        }
        val req = generation
        mutableState.value = mutableState.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val attachment = withContext(Dispatchers.IO) {
                    val client = TrpcClient(apiOrigin, ManagedTrpcSessions(mgr))
                    val input = JSONObject().put("id", sticker.id)
                    if (tenantId != null) input.put("tenantId", tenantId)
                    val res = client.mutation("stickers.prepareAttachment", input) as JSONObject
                    val cachedBytes = mutableState.value.bytesByFileKey[sticker.fileKey]
                        ?: runCatching {
                            NativeMediaClient(apiOrigin, ManagedTrpcSessions(mgr)).downloadImage(sticker.fileKey)
                        }.getOrNull()
                    NativeAdminAttachment(
                        fileId = res.getLong("fileId"),
                        fileKey = res.getString("fileKey"),
                        filename = res.optString("filename", "${sticker.name}.png"),
                        mimeType = res.optString("mimeType", sticker.mimeType),
                        fileSize = res.optLong("fileSize", sticker.fileSize),
                        previewBytes = cachedBytes?.copyOf(),
                        originalBytes = cachedBytes?.copyOf(),
                        originalFilename = res.optString("filename", "${sticker.name}.png"),
                        originalMimeType = res.optString("mimeType", sticker.mimeType),
                        isSticker = true,
                    )
                }
                if (req == generation) {
                    mutableState.value = mutableState.value.copy(busy = false)
                    onPrepared(Result.success(attachment))
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                if (req == generation) {
                    val msg = friendlyMessage(err)
                    mutableState.value = mutableState.value.copy(busy = false, error = msg)
                    onPrepared(Result.failure(Exception(msg, err)))
                }
            }
        }
    }

    private fun parseStickers(raw: JSONObject?): List<NativePersonalSticker> {
        val arr = raw?.optJSONArray("data") ?: return emptyList()
        return arr.objects().map(::parseSticker)
    }

    private fun parseSticker(item: JSONObject): NativePersonalSticker = NativePersonalSticker(
        id = item.getLong("id"),
        tenantId = item.optLong("tenantId", 0L),
        userId = item.optLong("userId", 0L),
        fileId = item.optLong("fileId", 0L),
        name = item.optString("name", "Figurinha"),
        category = item.optString("category", "geral"),
        fileKey = item.optString("fileKey", ""),
        mimeType = item.optString("mimeType", "image/png"),
        width = item.optInt("width", 512),
        height = item.optInt("height", 512),
        fileSize = item.optLong("fileSize", 0L),
        hasTransparency = item.optBoolean("hasTransparency", true),
        sourcePlatform = item.stringOrNull("sourcePlatform") ?: "pwa",
        mediaUrl = item.optString("mediaUrl", ""),
    )

    private fun friendlyMessage(error: Exception): String = when (error) {
        is TrpcException -> error.message ?: "Falha na operação de figurinhas."
        is NativeAuthException -> error.message ?: "Sessão expirada."
        is IOException -> "Sem conexão com o servidor."
        else -> error.message ?: "Não foi possível completar a operação de figurinhas."
    }
}
