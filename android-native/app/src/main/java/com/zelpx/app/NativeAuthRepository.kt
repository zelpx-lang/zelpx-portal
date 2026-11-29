package com.zelpx.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.OutputStreamWriter

class NativeAuthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("zelpx_native_auth", Context.MODE_PRIVATE)
    private val baseUrl = "https://zsrnjkndgbchfxibxiyd.supabase.co"
    private val publishableKey = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"

    data class AuthResult(val accessToken: String, val refreshToken: String, val userId: String, val email: String?)
    fun currentAccessToken(): String? = prefs.getString("access_token", null)
    fun currentUserId(): String? = prefs.getString("user_id", null)
    fun currentEmail(): String? = prefs.getString("email", null)

    @Synchronized fun signInWithPassword(email: String, password: String): AuthResult {
        require(email.isNotBlank() && password.isNotBlank()) { "Enter your email and password." }
        return saveSession(request("/auth/v1/token?grant_type=password", JSONObject().put("email", email.trim()).put("password", password), "POST"))
    }

    fun signUpCustomer(email: String, password: String, fullName: String, phone: String): JSONObject {
        require(email.isNotBlank() && password.length >= 8 && fullName.isNotBlank() && phone.isNotBlank()) {
            "Enter your name, phone, email, and a password with at least 8 characters."
        }
        return request("/auth/v1/signup", JSONObject()
            .put("email", email.trim()).put("password", password)
            .put("data", JSONObject().put("full_name", fullName.trim()).put("phone", phone.trim()).put("account_type", "customer")), "POST")
    }

    fun sendPasswordReset(email: String) {
        require(email.isNotBlank()) { "Enter your email address." }
        request("/auth/v1/recover?redirect_to=" + URLEncoder.encode("https://app.zelpx.com/reset-password", "UTF-8"),
            JSONObject().put("email", email.trim()), "POST")
    }

    fun currentProfileRole(): String {
        val token = currentAccessToken() ?: throw IllegalStateException("Please sign in again.")
        val id = currentUserId() ?: throw IllegalStateException("Please sign in again.")
        val encodedId = URLEncoder.encode("eq.$id", "UTF-8")
        val response = request("/rest/v1/profiles?select=role&id=$encodedId", null, "GET", token)
        val rows = response.optJSONArray("data")
        if (rows == null || rows.length() == 0) throw IllegalStateException("Your ZELPX profile is not ready yet. Please contact support.")
        return rows.getJSONObject(0).optString("role")
    }

    @Synchronized fun signOut() {
        val token = currentAccessToken()
        if (!token.isNullOrBlank()) runCatching { request("/auth/v1/logout", null, "POST", token) }
        prefs.edit().clear().apply()
    }

    private fun saveSession(json: JSONObject): AuthResult {
        val user = json.optJSONObject("user") ?: throw IllegalStateException("Supabase did not return a user.")
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        val id = user.optString("id")
        if (access.isBlank() || refresh.isBlank() || id.isBlank()) throw IllegalStateException("Supabase returned an incomplete sign-in session.")
        val email = user.optString("email").takeIf { it.isNotBlank() }
        prefs.edit().putString("access_token", access).putString("refresh_token", refresh)
            .putString("user_id", id).putString("email", email).apply()
        return AuthResult(access, refresh, id, email)
    }

    private fun request(path: String, body: JSONObject?, method: String, bearer: String? = null): JSONObject {
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer " + (bearer ?: publishableKey))
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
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
                throw IllegalStateException(message.ifBlank { "ZELPX request failed (HTTP $code)." })
            }
            return if (text.isBlank()) JSONObject() else if (text.trimStart().startsWith("[")) JSONObject().put("data", org.json.JSONArray(text)) else JSONObject(text)
        } finally { connection.disconnect() }
    }
}
