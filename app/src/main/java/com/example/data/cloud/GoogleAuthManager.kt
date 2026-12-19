package com.example.data.cloud

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

class GoogleSignInCancelledException(
    message: String = "Sign-in was cancelled. Please select a Google account to continue."
) : Exception(message)

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Singleton
class GoogleAuthManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val firebaseAuth: FirebaseAuth
) {
    companion object {
        private const val TAG = "GoogleAuthManager"
    }

    fun currentCloudUser(): CloudAuthUser? = firebaseAuth.currentUser?.toCloudAuthUser()

    private fun resolveWebClientId(): String {
        val resId = appContext.resources.getIdentifier(
            "default_web_client_id",
            "string",
            appContext.packageName
        )
        return if (resId != 0) appContext.getString(resId).trim() else ""
    }

    suspend fun signInInteractive(context: Context): Result<CloudAuthUser> {
        val webClientId = resolveWebClientId()
        if (webClientId.isBlank()) {
            return Result.failure(
                IllegalStateException("Google Sign-In Web Client ID is not configured in google-services.json.")
            )
        }
        val activity = context.findActivity()
            ?: return Result.failure(IllegalStateException("An active Activity context is required for Google Sign-In."))

        val credentialManager = CredentialManager.create(activity)
        val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInWithGoogleOption)
            .build()

        return try {
            val response = credentialManager.getCredential(
                context = activity,
                request = request
            )
            exchangeGoogleCredential(response.credential)
        } catch (cancelled: GetCredentialCancellationException) {
            Log.w(
                TAG,
                "CredentialManager interactive Google Sign-In cancelled (check registered SHA-1/SHA-256 fingerprint or user dismissal).",
                cancelled
            )
            Result.failure(GoogleSignInCancelledException())
        } catch (noCred: NoCredentialException) {
            Log.w(TAG, "No Google credentials available on device.", noCred)
            Result.failure(IllegalStateException("No Google account found on this device. Add one in Android Settings."))
        } catch (credErr: GetCredentialException) {
            Log.w(TAG, "CredentialManager error during sign-in: ${credErr.type}", credErr)
            Result.failure(IllegalStateException(credErr.localizedMessage ?: "Google Sign-In failed."))
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected sign-in error", t)
            Result.failure(t)
        }
    }

    suspend fun trySilentSignIn(context: Context): Result<CloudAuthUser> {
        firebaseAuth.currentUser?.let { existing ->
            return Result.success(existing.toCloudAuthUser())
        }
        val webClientId = resolveWebClientId()
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("Web Client ID missing"))
        }
        val activity = context.findActivity()
            ?: return Result.failure(IllegalStateException("Activity required"))
        val credentialManager = CredentialManager.create(activity)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()
        return try {
            val response = credentialManager.getCredential(
                context = activity,
                request = request
            )
            exchangeGoogleCredential(response.credential)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun switchAccount(context: Context): Result<CloudAuthUser> {
        withContext(NonCancellable) {
            runCatching {
                CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
            }
            firebaseAuth.signOut()
        }
        return signInInteractive(context)
    }

    suspend fun signOut() {
        withContext(NonCancellable) {
            runCatching {
                CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
            }.onFailure { err ->
                Log.w(TAG, "Failed to clear credential state on sign-out", err)
            }
            firebaseAuth.signOut()
        }
    }

    private suspend fun exchangeGoogleCredential(credential: androidx.credentials.Credential): Result<CloudAuthUser> {
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            val authResult = firebaseAuth.signInWithCredential(firebaseCred).awaitTask()
            val user = authResult.user
                ?: return Result.failure(IllegalStateException("Firebase authentication returned empty user."))
            return Result.success(user.toCloudAuthUser())
        }
        return Result.failure(IllegalStateException("Unsupported credential type returned by Google Sign-In."))
    }
}

fun FirebaseUser.toCloudAuthUser(): CloudAuthUser = CloudAuthUser(
    uid = uid,
    email = email.orEmpty(),
    displayName = displayName?.takeIf { it.isNotBlank() } ?: email.orEmpty().substringBefore('@').ifBlank { "Trader" },
    photoUrl = photoUrl?.toString()
)
