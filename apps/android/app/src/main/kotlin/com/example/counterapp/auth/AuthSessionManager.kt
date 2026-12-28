package com.example.counterapp.auth

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.counterapp.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

data class SignedInGoogleUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val photoUrl: String?
)

class AuthCancelledException(
    message: String = "Google Sign-In was cancelled"
) : Exception(message)

interface AuthSessionManager {
    val currentUser: StateFlow<SignedInGoogleUser?>
    suspend fun signInWithGoogle(activityContext: Context): Result<SignedInGoogleUser>
    suspend fun getValidIdToken(forceRefresh: Boolean = false): String?
    suspend fun signOut(context: Context? = null)
}

class FirebaseAuthSessionManager(
    private val firebaseAuth: FirebaseAuth = FirebaseAuth.getInstance()
) : AuthSessionManager {
    private val _currentUser = MutableStateFlow(firebaseAuth.currentUser?.toSignedInUser())
    override val currentUser: StateFlow<SignedInGoogleUser?> = _currentUser.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        _currentUser.value = auth.currentUser?.toSignedInUser()
    }

    init {
        firebaseAuth.addAuthStateListener(authStateListener)
    }

    override suspend fun signInWithGoogle(activityContext: Context): Result<SignedInGoogleUser> {
        return try {
            val webClientId = activityContext.getString(R.string.default_web_client_id)
            val credentialManager = CredentialManager.create(activityContext)

            val response = fetchGoogleCredential(activityContext, credentialManager, webClientId)
            val credential = response.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.failure(
                    IllegalStateException("Unexpected credential type: ${credential.type}")
                )
            }

            val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            val firebaseCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
            val authResult = firebaseAuth.signInWithCredential(firebaseCredential).await()
            val signedInUser = authResult.user?.toSignedInUser()
                ?: return Result.failure(
                    IllegalStateException("Firebase sign-in completed without a user profile")
                )

            _currentUser.value = signedInUser
            Result.success(signedInUser)
        } catch (cancelled: GetCredentialCancellationException) {
            Result.failure(AuthCancelledException(cancelled.message ?: "Google Sign-In cancelled"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun fetchGoogleCredential(
        activityContext: Context,
        credentialManager: CredentialManager,
        webClientId: String
    ): GetCredentialResponse {
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()
        val primaryRequest = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        return try {
            credentialManager.getCredential(context = activityContext, request = primaryRequest)
        } catch (_: NoCredentialException) {
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val fallbackRequest = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            credentialManager.getCredential(context = activityContext, request = fallbackRequest)
        }
    }

    override suspend fun getValidIdToken(forceRefresh: Boolean): String? {
        val user = firebaseAuth.currentUser ?: return null
        return user.getIdToken(forceRefresh).await().token
    }

    override suspend fun signOut(context: Context?) {
        firebaseAuth.signOut()
        _currentUser.value = null
        if (context != null) {
            runCatching {
                CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
            }
        }
    }

    private fun FirebaseUser.toSignedInUser(): SignedInGoogleUser = SignedInGoogleUser(
        uid = uid,
        email = email,
        displayName = displayName,
        photoUrl = photoUrl?.toString()
    )
}
