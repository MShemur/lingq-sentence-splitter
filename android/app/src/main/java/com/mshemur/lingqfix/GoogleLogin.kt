package com.mshemur.lingqfix

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

// «Войти через Google» for our server (web/server/google.ts): Credential Manager gives a Google ID token made for the
// server's web OAuth client (its id comes from GET <srvUrl>/auth/config), the server checks that it is the owner's
// account and answers the server token, which is saved like a pasted one.
// Google Cloud also needs an "Android" OAuth client with this package and the SHA-1 of the release key (CI prints it).

object GoogleLogin {
    private fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    /** Signs in and returns the server token; throws with a Russian message. */
    suspend fun signIn(ctx: Context, srvUrl: String): String {
        val act = ctx.findActivity() ?: error("Нет окна для входа")
        val clientId = withContext(Dispatchers.IO) {
            LingqApi.http.newCall(Request.Builder().url("$srvUrl/auth/config").build()).execute().use { r ->
                if (!r.isSuccessful) error("Сервер: HTTP ${r.code}")
                JSONObject(r.body?.string().orEmpty()).optString("clientId")
            }
        }
        if (clientId.isBlank()) error("На сервере не настроен вход через Google (GOOGLE_CLIENT_ID)")

        val req = GetCredentialRequest(listOf(GetSignInWithGoogleOption.Builder(clientId).build()))
        val cred = CredentialManager.create(act).getCredential(act, req).credential
        if (cred !is CustomCredential || cred.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            error("Google не дал вход")
        }
        val g = GoogleIdTokenCredential.createFrom(cred.data)

        return withContext(Dispatchers.IO) {
            val body = JSONObject().put("idToken", g.idToken).toString().toRequestBody("application/json".toMediaType())
            LingqApi.http.newCall(Request.Builder().url("$srvUrl/auth/google").post(body).build()).execute().use { r ->
                val j = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrDefault(JSONObject())
                if (!r.isSuccessful) error(j.optString("detail").ifBlank { "Сервер: HTTP ${r.code}" })
                j.optString("token").ifBlank { error("Сервер не дал токен") }
            }
        }.also { AppLog.add("app", "Вход через Google: токен сервера получен") }
    }
}
