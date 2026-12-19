package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** How to sign in to one cloud with OAuth 2 (authorization code with PKCE). */
data class OAuthConfig(
    val authUrl: String,
    val tokenUrl: String,
    val clientId: String,
    val clientSecret: String? = null,
    val scopes: List<String> = emptyList(),
    val redirectUri: String,
    val extraAuth: Map<String, String> = emptyMap(),
    /** pCloud wants the code sent as query parameters and its answer has no expiry. */
    val tokenAsQuery: Boolean = false,
)

@Serializable
data class TokenSet(val access: String, val refresh: String? = null, val expiresAt: Long = Long.MAX_VALUE, val extra: Map<String, String> = emptyMap())

class NeedsSignIn(service: String) : IOException("Sign in to $service again")

object OAuth {
    private val rnd = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun verifier(): String = ByteArray(32).also { rnd.nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    /** The sign-in page to open in the browser. */
    fun authorizeUrl(c: OAuthConfig, verifier: String, state: String): String =
        c.authUrl.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", c.clientId)
            .addQueryParameter("response_type", "code")
            .apply { if (c.redirectUri.isNotBlank()) addQueryParameter("redirect_uri", c.redirectUri) }
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challenge(verifier))
            .addQueryParameter("code_challenge_method", "S256")
            .apply { if (c.scopes.isNotEmpty()) addQueryParameter("scope", c.scopes.joinToString(" ")) }
            .apply { c.extraAuth.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build().toString()

    private fun parse(body: String, oldRefresh: String?, extra: Map<String, String>): TokenSet {
        val o = json.parseToJsonElement(body).jsonObject
        o["error"]?.let { throw IOException("Sign-in failed: ${o["error_description"]?.jsonPrimitive?.content ?: it.jsonPrimitive.content}") }
        if (o["result"]?.jsonPrimitive?.content?.let { it != "0" } == true) throw IOException("Sign-in failed: ${o["error"]?.jsonPrimitive?.content ?: body.take(200)}")
        val access = o["access_token"]?.jsonPrimitive?.content ?: throw IOException("No access token in the answer")
        val expires = o["expires_in"]?.jsonPrimitive?.content?.toLongOrNull()
        return TokenSet(
            access = access,
            refresh = o["refresh_token"]?.jsonPrimitive?.content ?: oldRefresh,
            expiresAt = if (expires != null) System.currentTimeMillis() + expires * 1000 else Long.MAX_VALUE,
            extra = extra,
        )
    }

    private fun post(c: OAuthConfig, fields: Map<String, String>): String {
        val req = if (c.tokenAsQuery) {
            val u = c.tokenUrl.toHttpUrl().newBuilder().apply { fields.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            Request.Builder().url(u).get().build()
        } else {
            val f = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
            Request.Builder().url(c.tokenUrl).post(f).build()
        }
        return Http.client.newCall(req).execute().use { it.body?.string() ?: throw IOException("Empty answer from sign-in") }
    }

    suspend fun exchange(c: OAuthConfig, code: String, verifier: String, extra: Map<String, String> = emptyMap()): TokenSet = withContext(Dispatchers.IO) {
        val f = mutableMapOf("grant_type" to "authorization_code", "code" to code, "client_id" to c.clientId, "code_verifier" to verifier)
        if (c.redirectUri.isNotBlank()) f["redirect_uri"] = c.redirectUri
        c.clientSecret?.let { f["client_secret"] = it }
        parse(post(c, f), null, extra)
    }

    suspend fun refresh(c: OAuthConfig, t: TokenSet): TokenSet = withContext(Dispatchers.IO) {
        val r = t.refresh ?: throw NeedsSignIn(c.authUrl.toHttpUrl().host)
        val f = mutableMapOf("grant_type" to "refresh_token", "refresh_token" to r, "client_id" to c.clientId)
        c.clientSecret?.let { f["client_secret"] = it }
        if (c.scopes.isNotEmpty()) f["scope"] = c.scopes.joinToString(" ")
        parse(post(c, f), r, t.extra)
    }
}

/** Keeps one account's tokens fresh and saves each new set through [save]. */
class TokenKeeper(private val config: OAuthConfig, private var tokens: TokenSet, private val save: (TokenSet) -> Unit) {
    private val lock = Mutex()
    val extra: Map<String, String> get() = tokens.extra

    suspend fun access(): String = lock.withLock {
        if (System.currentTimeMillis() > tokens.expiresAt - 60_000) {
            tokens = OAuth.refresh(config, tokens)
            save(tokens)
        }
        tokens.access
    }
}
