package com.gydlab.gydfile.data

import com.gydlab.gydfile.core.vfs.FsKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A saved cloud or server. Passwords and keys are stored sealed by [SecretBox]. */
@Serializable
data class Connection(
    val id: String = "c-" + UUID.randomUUID().toString().take(8),
    val kind: FsKind,
    val title: String,
    val host: String = "",
    val port: Int = 0,
    val share: String = "",
    val user: String = "",
    val sealedSecret: String = "",
    val sealedKey: String = "",
    val path: String = "/",
    val secure: Boolean = false,
    val fingerprint: String? = null,
    /** For Google and other cloud accounts: the account's email. */
    val account: String = "",
    /** For S3: the bucket's region. */
    val region: String = "",
)

class ConnectionStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ser = ListSerializer(Connection.serializer())
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<Connection>> = _all

    private fun load(): List<Connection> =
        if (file.exists()) runCatching { json.decodeFromString(ser, file.readText()) }.getOrDefault(emptyList()) else emptyList()

    @Synchronized private fun save(list: List<Connection>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(ser, list))
        _all.value = list
    }

    fun get(id: String) = _all.value.firstOrNull { it.id == id }
    fun upsert(c: Connection) = save(_all.value.filterNot { it.id == c.id } + c)
    fun remove(id: String) = save(_all.value.filterNot { it.id == id })
}
