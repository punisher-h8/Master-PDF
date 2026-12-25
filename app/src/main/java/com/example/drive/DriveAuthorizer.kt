package com.example.drive

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.io.IOException

/** The only access the app asks for: a hidden folder of its own. Nothing else in Drive is visible to it. */
internal const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

/** Gives access tokens. They are kept by Google Play services, never by the app. */
interface DriveAuthorizer {
    /**
     * Never shows anything. Throws [DrivePermissionException] if the user has to agree first, and another
     * IOException if that cannot be told right now.
     */
    suspend fun token(account: DriveAccount): String

    /** Has the next [token] be a new one. */
    suspend fun clear(token: String)
}

class GoogleDriveAuthorizer(context: Context) : DriveAuthorizer {
    private val client = Identity.getAuthorizationClient(context.applicationContext)

    override suspend fun token(account: DriveAccount): String {
        if (account.email.isBlank()) throw DriveAccountMissingException()
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
            // Without it another account on the phone could be used.
            .setAccount(Account(account.email, "com.google"))
            .build()
        val result = try {
            withTimeout(TIMEOUT_MS) { client.authorize(request).await() }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Google Play services did not answer")
        } catch (e: ApiException) {
            throw authorizationFailure(e.statusCode)
        }
        if (result.hasResolution()) throw DrivePermissionException(result.pendingIntent)
        return result.accessToken ?: throw DriveRejectedException("no token")
    }

    override suspend fun clear(token: String) {
        try {
            client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            // The retry then fails like the first try did.
        }
    }
}

private const val TIMEOUT_MS = 30_000L

/** Refuses to act for anyone but the signed-in user, whoever still asks after a sign-out. */
class SignedInAuthorizer(
    private val google: DriveAuthorizer,
    private val currentAccount: () -> DriveAccount?
) : DriveAuthorizer {
    override suspend fun token(account: DriveAccount): String {
        if (currentAccount()?.uid != account.uid) throw DriveSignedOutException()
        return google.token(account)
    }

    override suspend fun clear(token: String) = google.clear(token)
}

/** The one the app uses. */
fun driveAuthorizer(context: Context): DriveAuthorizer =
    SignedInAuthorizer(GoogleDriveAuthorizer(context), DriveSession::current)

internal fun authorizationFailure(statusCode: Int): IOException = when (statusCode) {
    CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT, CommonStatusCodes.INTERRUPTED ->
        IOException("Google Play services has no connection")
    // The account was removed from the phone, or needs its password again.
    CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT -> DriveAccountMissingException()
    CommonStatusCodes.RESOLUTION_REQUIRED -> DrivePermissionException()
    else -> DriveRejectedException("authorization status $statusCode")
}
