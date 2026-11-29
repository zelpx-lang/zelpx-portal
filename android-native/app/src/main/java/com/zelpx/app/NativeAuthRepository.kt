package com.zelpx.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.OutputStreamWriter

/**
 * Native Supabase Auth foundation.
 * Uses only the public publishable key; never embeds a service-role key.
 */
class NativeAuthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("zelpx_native_auth", Context.MODE_PRIVATE)
    private val baseUrl = "https://zsrnjkndgbchfxibxiyd.supabase.co"
    private val publishableKey = "sb_publishable_prE7ENnFQaUGIq3h8U8_uAQ_V9SjuBnb"

    data class AuthResult(val accessToken: String, val refreshToken: String, val userId: String, val email: String?)

    fun currentAccessToken(): String? = prefs.getString("access_token", null)
    fun currentUserId(): String? = prefs.getString("user_id", null)
    fun currentEmail(): String? = prefs.getString("email", null)

    @Synchronized
    fun signInWithPassword(email: String, password: String): AuthResult {
        require(email.isNotBlank() && password.isNotBlank()) { "Enter your email and password." }
        val result = request(
            "/auth/v1/token?grant_type=password",
            JSONObject().put("email", email.trim()).put("password", password),
            "POST"
        )
        return saveSession(result)
    }

    @Synchronized
    fun signUp(email: String, password: String): JSONObject {
        require(email.isNotBlank() && password.length >= 8) { "Enter a valid email and a password with at least 8 characters." }
        return request(
            "/auth/v1/signup",
            JSONObject().put("email", email.trim()).put("password", password),
            "POST"
        )
    }

    fun sendPasswordReset(email: String) {
        require(email.isNotBlank()) { "Enter your email address." }
        request(
            "/auth/v1/recover?redirect_to=" + URLEncoder.encode("https://app.zelpx.com/reset-password", "UTF-8"),
            JSONObject().put("email", email.trim()),
            "POST"
        )
    }

    @Synchronized
    fun signOut() {
        val token = currentAccessToken()
        if (!token.isNullOrBlank()) {
            runCatching { request("/auth/v1/logout", null, "POST", token) }
        }
        prefs.edit().clear().apply()
    }

    @Synchronized
    fun acceptSession(accessToken: String, refreshToken: String, userId: String, email: String?) {
        prefs.edit()
            .putString("access_token", accessToken)
            .putString("refresh_token", refreshToken)
            .putString("user_id", userId)
            .putString("email", email)
            .apply()
    }

    private fun saveSession(json: JSONObject): AuthResult {
        val user = json.optJSONObject("user") ?: throw IllegalStateException("Supabase did not return a user.")
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        val id = user.optString("id")
        if (access.isBlank() || refresh.isBlank() || id.isBlank()) {
            throw IllegalStateException("Supabase returned an incomplete sign-in session.")
        }
        val email = user.optString("email").takeIf { it.isNotBlank() }
        acceptSession(access, refresh, id, email)
        return AuthResult(access, refresh, id, email)
    }

    private fun request(path: String, body: JSONObject?, method: String, bearer: String? = null): JSONObject {
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            if (!bearer.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching {
                    val error = JSONObject(text)
                    error.optString("msg").ifBlank { error.optString("message").ifBlank { error.optString("error_description") } }
                }.getOrNull().orEmpty()
                throw IllegalStateException(message.ifBlank { "Authentication failed (HTTP $code)." })
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}
