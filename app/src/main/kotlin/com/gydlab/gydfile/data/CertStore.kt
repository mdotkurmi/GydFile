package com.gydlab.gydfile.data

import com.gydlab.gydfile.core.sign.Certificates
import com.gydlab.gydfile.core.sign.Identity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** A signing certificate kept in GydFile's private folder. The key stays locked by its password. */
@Serializable
data class SavedCert(
    val id: String, val name: String, val email: String? = null, val issuer: String, val selfSigned: Boolean,
    val validUntil: Long, val madeHere: Boolean = false,
)

/**
 * The person's signing certificates: ones they import (.p12 / .pfx from a certificate authority,
 * their employer, or a government ID scheme) and ones GydFile makes for them. Only the
 * password-protected file is kept; the password is asked each time they sign, as Adobe does.
 */
class CertStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val index = File(dir, "certs.json")
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<SavedCert>> = _all

    private fun load(): List<SavedCert> = runCatching { json.decodeFromString(ListSerializer(SavedCert.serializer()), index.readText()) }.getOrDefault(emptyList())
    private fun write(list: List<SavedCert>) { dir.mkdirs(); index.writeText(json.encodeToString(ListSerializer(SavedCert.serializer()), list)); _all.value = list }

    /** Checks the password, then keeps the file. */
    @Synchronized fun add(p12: ByteArray, password: CharArray, madeHere: Boolean = false): SavedCert {
        val id = Certificates.open(p12, password)
        val c = SavedCert(UUID.randomUUID().toString(), id.name, id.email, id.issuer, id.selfSigned, id.validUntil.time, madeHere)
        dir.mkdirs()
        File(dir, "${c.id}.p12").writeBytes(p12)
        File(dir, "${c.id}.cer").writeBytes(id.cert.encoded)
        write(_all.value + c)
        return c
    }

    fun open(id: String, password: CharArray): Identity {
        val f = File(dir, "$id.p12")
        if (!f.exists()) throw IOException("This certificate is no longer on the phone")
        return Certificates.open(f.readBytes(), password)
    }

    /** The public part (no key), for others to add to their trusted list. */
    fun publicCert(id: String): ByteArray = File(dir, "$id.cer").readBytes()

    /** The whole password-protected file, to keep a backup. */
    fun backup(id: String): ByteArray = File(dir, "$id.p12").readBytes()

    @Synchronized fun remove(id: String) {
        File(dir, "$id.p12").delete(); File(dir, "$id.cer").delete()
        write(_all.value.filterNot { it.id == id })
    }
}
