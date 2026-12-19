package com.gydlab.gydfile.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.gydlab.gydfile.BuildConfig
import com.gydlab.gydfile.core.vfs.BoxFs
import com.gydlab.gydfile.core.vfs.DropboxFs
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.OAuth
import com.gydlab.gydfile.core.vfs.OAuthConfig
import com.gydlab.gydfile.core.vfs.OneDriveFs
import com.gydlab.gydfile.core.vfs.PCloudFs
import com.gydlab.gydfile.core.vfs.TokenKeeper
import com.gydlab.gydfile.core.vfs.TokenSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The clouds that sign in through their own web page (OAuth). */
enum class Cloud(val kind: FsKind, val label: String, val hasSecret: Boolean, val console: String, val idLabel: String) {
    ONEDRIVE(FsKind.ONEDRIVE, "OneDrive", false, "https://entra.microsoft.com", "Application (client) ID"),
    DROPBOX(FsKind.DROPBOX, "Dropbox", false, "https://www.dropbox.com/developers/apps", "App key"),
    BOX(FsKind.BOX, "Box", true, "https://app.box.com/developers/console", "Client ID"),
    PCLOUD(FsKind.PCLOUD, "pCloud", true, "https://docs.pcloud.com/my_apps/", "Client ID");

    companion object { fun of(kind: FsKind) = entries.firstOrNull { it.kind == kind } }
}

data class CloudApp(val id: String, val secret: String, val redirect: String)

class NotSetUp(val cloud: Cloud) : IOException("${cloud.label} sign-in isn't set up yet")

/**
 * Signs in to OneDrive, Dropbox, Box and pCloud in the browser and keeps each account's tokens,
 * sealed by [SecretBox] inside its [Connection].
 */
class CloudAuth(private val context: Context, private val store: ConnectionStore) {
    private val p = context.getSharedPreferences("cloud-auth", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val keepers = ConcurrentHashMap<String, TokenKeeper>()
    private val http = OkHttpClient()

    private val _results = MutableSharedFlow<Result<Connection>>(extraBufferCapacity = 4)
    /** Each finished (or failed) sign-in. */
    val results: SharedFlow<Result<Connection>> = _results

    private fun built(c: Cloud): CloudApp = when (c) {
        Cloud.ONEDRIVE -> CloudApp(BuildConfig.ONEDRIVE_ID, "", REDIRECT)
        Cloud.DROPBOX -> CloudApp(BuildConfig.DROPBOX_KEY, "", REDIRECT)
        Cloud.BOX -> CloudApp(BuildConfig.BOX_ID, BuildConfig.BOX_SECRET, REDIRECT)
        Cloud.PCLOUD -> CloudApp(BuildConfig.PCLOUD_ID, BuildConfig.PCLOUD_SECRET, REDIRECT)
    }

    /** The app registration for [c]: what was typed in GydFile, else what the build carries. */
    fun app(c: Cloud): CloudApp? {
        val b = built(c)
        val id = p.getString("${c.name}.id", null)?.takeIf { it.isNotBlank() } ?: b.id
        if (id.isBlank()) return null
        val secret = p.getString("${c.name}.secret", null)?.let { SecretBox.open(it) }?.takeIf { it.isNotBlank() } ?: b.secret
        if (c.hasSecret && secret.isBlank()) return null
        val redirect = p.getString("${c.name}.redirect", null) ?: b.redirect
        return CloudApp(id, secret, redirect)
    }

    fun saveApp(c: Cloud, id: String, secret: String, redirect: String) {
        p.edit().putString("${c.name}.id", id.trim())
            .putString("${c.name}.secret", if (secret.isNotBlank()) SecretBox.seal(secret.trim()) else "")
            .putString("${c.name}.redirect", redirect.trim()).apply()
    }

    fun config(c: Cloud, tokenHost: String? = null): OAuthConfig {
        val a = app(c) ?: throw NotSetUp(c)
        return when (c) {
            Cloud.ONEDRIVE -> OneDriveFs.config(a.id, a.redirect)
            Cloud.DROPBOX -> DropboxFs.config(a.id, a.redirect)
            Cloud.BOX -> BoxFs.config(a.id, a.secret, a.redirect)
            Cloud.PCLOUD -> PCloudFs.config(a.id, a.secret, a.redirect).let { if (tokenHost != null) it.copy(tokenUrl = "https://$tokenHost/oauth2_token") else it }
        }
    }

    /** Opens the cloud's sign-in page. Returns false when the page shows a code to paste back (no redirect set). */
    fun start(c: Cloud, replacing: String? = null): Boolean {
        val conf = config(c)
        val verifier = OAuth.verifier()
        val state = UUID.randomUUID().toString()
        p.edit().putString("pending.cloud", c.name).putString("pending.verifier", verifier).putString("pending.state", state)
            .putString("pending.replacing", replacing ?: "").apply()
        val url = OAuth.authorizeUrl(conf, verifier, state)
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return conf.redirectUri.isNotBlank()
    }

    fun pendingCloud(): Cloud? = p.getString("pending.cloud", null)?.let { runCatching { Cloud.valueOf(it) }.getOrNull() }

    /** Handles gydfile://oauth?code=…&state=… from the browser. */
    suspend fun finishRedirect(uri: Uri) {
        val r = runCatching {
            uri.getQueryParameter("error")?.let { throw IOException(uri.getQueryParameter("error_description") ?: it) }
            if (uri.getQueryParameter("state") != p.getString("pending.state", "")) throw IOException("This sign-in didn't come from GydFile, so it was ignored")
            val code = uri.getQueryParameter("code") ?: throw IOException("The sign-in page gave no code")
            finish(code, uri.getQueryParameter("hostname"))
        }
        _results.emit(r)
    }

    /** Finishes with a code the person pasted (for clouds set up without a redirect). */
    suspend fun finishPasted(code: String) { _results.emit(runCatching { finish(code.trim(), null) }) }

    private suspend fun finish(code: String, pcloudHost: String?): Connection = withContext(Dispatchers.IO) {
        val c = pendingCloud() ?: throw IOException("No sign-in was waiting")
        val verifier = p.getString("pending.verifier", "")!!
        val replacing = p.getString("pending.replacing", "")!!
        p.edit().remove("pending.cloud").remove("pending.verifier").remove("pending.state").remove("pending.replacing").apply()
        val host = pcloudHost?.takeIf { it.endsWith("pcloud.com") } ?: "api.pcloud.com"
        val tokens = OAuth.exchange(config(c, if (c == Cloud.PCLOUD) host else null), code, verifier, if (c == Cloud.PCLOUD) mapOf("host" to host) else emptyMap())
        val who = runCatching { account(c, tokens.access, host) }.getOrDefault("")
        val old = store.get(replacing)
        val conn = (old ?: Connection(kind = c.kind, title = "")).copy(
            title = old?.title ?: (c.label + if (who.isNotBlank()) " · $who" else ""),
            account = who, host = if (c == Cloud.PCLOUD) host else "",
            sealedSecret = SecretBox.seal(json.encodeToString(TokenSet.serializer(), tokens)),
        )
        if (old == null && who.isNotBlank() && store.all.value.any { it.kind == c.kind && it.account == who }) throw IOException("$who is already connected")
        keepers.remove(conn.id)
        store.upsert(conn)
        conn
    }

    private fun account(c: Cloud, token: String, pcloudHost: String): String {
        fun get(url: String, post: Boolean = false): JSONObject {
            val b = Request.Builder().url(url).header("Authorization", "Bearer $token")
            if (post) b.post("null".toRequestBody("application/json".toMediaType()))
            return http.newCall(b.build()).execute().use { JSONObject(it.body!!.string()) }
        }
        return when (c) {
            Cloud.ONEDRIVE -> get("https://graph.microsoft.com/v1.0/me").let { it.optString("mail").ifBlank { it.optString("userPrincipalName") } }
            Cloud.DROPBOX -> get("https://api.dropboxapi.com/2/users/get_current_account", post = true).optString("email")
            Cloud.BOX -> get("https://api.box.com/2.0/users/me").optString("login")
            Cloud.PCLOUD -> get("https://$pcloudHost/userinfo?access_token=$token").optString("email")
        }
    }

    /** A fresh access token for a saved cloud connection. */
    suspend fun token(conn: Connection): String {
        val c = Cloud.of(conn.kind) ?: throw IOException("Not a cloud sign-in")
        val keeper = keepers.getOrPut(conn.id) {
            val tokens = runCatching { json.decodeFromString(TokenSet.serializer(), SecretBox.open(conn.sealedSecret)) }.getOrNull()
                ?: throw IOException("Sign in to ${c.label} again")
            TokenKeeper(config(c, conn.host.ifBlank { null }), tokens) { fresh ->
                store.get(conn.id)?.let { store.upsert(it.copy(sealedSecret = SecretBox.seal(json.encodeToString(TokenSet.serializer(), fresh)))) }
            }
        }
        return keeper.access()
    }

    companion object { const val REDIRECT = "gydfile://oauth" }
}
