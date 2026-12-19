package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream

/** Small helpers shared by the cloud locations that speak JSON over HTTPS with a bearer token. */
internal class CloudApi(private val token: suspend () -> String) {
    val json = Json { ignoreUnknownKeys = true }
    val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun req(url: String): Request.Builder = Request.Builder().url(url).header("Authorization", "Bearer ${token()}")

    suspend fun send(b: Request.Builder, what: String, allow: Set<Int> = emptySet()): Pair<Int, JsonObject?> = withContext(Dispatchers.IO) {
        val r = Http.client.newCall(b.build()).execute()
        if (!r.isSuccessful && r.code !in allow) Http.check(r, what)
        r.use {
            val text = it.body?.string().orEmpty()
            it.code to (if (text.isBlank()) null else runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull())
        }
    }

    suspend fun get(url: String, what: String) = send(req(url).get(), what).second ?: JsonObject(emptyMap())
    suspend fun post(url: String, body: String, what: String, allow: Set<Int> = emptySet()) = send(req(url).post(body.toRequestBody(jsonType)), what, allow)
    suspend fun stream(b: Request.Builder, what: String): InputStream = withContext(Dispatchers.IO) {
        Http.check(Http.client.newCall(b.build()).execute(), what).body!!.byteStream()
    }

    fun body(s: String): RequestBody = s.toRequestBody(jsonType)
}

/** Escapes JSON for an HTTP header, where only ASCII may appear (Dropbox-API-Arg). */
internal fun headerJson(s: String): String = buildString {
    for (ch in s) if (ch.code > 126) append("\\u%04x".format(ch.code)) else append(ch)
}
