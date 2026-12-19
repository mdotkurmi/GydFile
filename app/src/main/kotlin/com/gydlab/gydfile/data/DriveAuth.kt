package com.gydlab.gydfile.data

import android.accounts.Account
import android.accounts.AccountManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.tasks.await
import java.io.IOException

/**
 * Google sign-in for Drive. Each Google account is asked for separately, so several accounts can
 * be connected. When Google needs the person's OK, [consent] carries the screen to show.
 */
class DriveAuth(private val context: Context) {
    class NeedsConsent(val intent: PendingIntent) : IOException("Google needs you to sign in again")

    private val scope = Scope("https://www.googleapis.com/auth/drive")
    private val _consent = MutableSharedFlow<PendingIntent>(extraBufferCapacity = 1)
    val consent: SharedFlow<PendingIntent> = _consent

    private fun request(account: String?, scopes: List<Scope> = listOf(scope)) = AuthorizationRequest.builder()
        .setRequestedScopes(scopes)
        .apply { if (!account.isNullOrBlank()) setAccount(Account(account, "com.google")) }
        .build()

    /** An access token for [account]. Shows Google's sign-in when needed. */
    suspend fun token(account: String?): String {
        val result = Identity.getAuthorizationClient(context).authorize(request(account)).await()
        if (result.hasResolution()) {
            val pi = result.pendingIntent ?: throw IOException("Google sign-in can't start")
            _consent.tryEmit(pi)
            throw NeedsConsent(pi)
        }
        return result.accessToken ?: throw IOException("Google gave no access")
    }

    /** A token for [account] with other Google scopes, such as Google Photos'. Shows Google's OK screen when needed. */
    suspend fun tokenFor(account: String, scopes: List<String>): String {
        val result = Identity.getAuthorizationClient(context).authorize(request(account, scopes.map { Scope(it) })).await()
        if (result.hasResolution()) {
            val pi = result.pendingIntent ?: throw IOException("Google sign-in can't start")
            _consent.tryEmit(pi)
            throw NeedsConsent(pi)
        }
        return result.accessToken ?: throw IOException("Google gave no access")
    }

    /**
     * Android's own account chooser, listing every Google account on the phone plus "Add account".
     * Asking for the account first is what lets several accounts be connected: without it Google
     * silently reuses the account that was signed in last.
     */
    fun chooser(): Intent = AccountManager.newChooseAccountIntent(
        null, null, arrayOf("com.google"), null, null, null, null,
    )

    /** The email picked in [chooser]'s result. */
    fun chosen(data: Intent?): String? = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)

    /** Starts adding [account]: returns a token now, or the sign-in screen to show. */
    suspend fun begin(account: String): Pair<String?, PendingIntent?> {
        val result = Identity.getAuthorizationClient(context).authorize(request(account)).await()
        return if (result.hasResolution()) null to result.pendingIntent else result.accessToken to null
    }

    fun finish(data: Intent?): AuthorizationResult = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
}
