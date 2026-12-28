package dev.daily

import android.app.Activity
import android.util.Base64
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.SecureRandom

class NativeAuth(private val activity: Activity) {
    sealed interface Result {
        data class Token(val token: String, val nonce: String, val name: String?) : Result
        data object Cancelled : Result
        data class Failed(val reason: String, val code: String) : Result
    }

    suspend fun google(): Result {
        val nonce = Base64.encodeToString(
            ByteArray(32).also(SecureRandom()::nextBytes),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_SERVER_CLIENT_ID)
            .setNonce(nonce)
            .build()

        return try {
            val credential = CredentialManager.create(activity)
                .getCredential(
                    activity,
                    GetCredentialRequest.Builder().addCredentialOption(option).build(),
                )
                .credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.Failed("Unexpected credential", credential.type)
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            Result.Token(google.idToken, nonce, google.displayName)
        } catch (error: GetCredentialCancellationException) {
            // Play services reports a missing or wrong OAuth client as a
            // cancel too, told apart only by its message.
            if (error.message?.contains(misconfigured) == true) {
                Result.Failed(error.message.orEmpty(), error.type)
            } else {
                Result.Cancelled
            }
        } catch (error: GetCredentialException) {
            Result.Failed(error.message ?: "Google sign-in failed", error.type)
        } catch (error: GoogleIdTokenParsingException) {
            Result.Failed(error.message ?: "Unreadable token", "parsing")
        }
    }

    private companion object {
        val misconfigured = Regex("""\[(10|16|28444)]""")
    }
}
