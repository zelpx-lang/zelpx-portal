package com.zelpx.app

import android.content.Context
import android.provider.Settings
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val ZELPX_FCM_SUPABASE_URL = "https://zsrnjkndgbchfxibxiyd.supabase.co"
private const val ZELPX_FCM_ANON_KEY = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"

fun registerZelpxFcmToken(context: Context, accessToken: String, role: String) {
    if (accessToken.isBlank() || role !in setOf("customer", "contractor")) return
    runCatching { ZelpxFirebaseConfig.initialize(context) }
        .onFailure { android.util.Log.e("ZELPX-FCM", "Firebase initialization failed", it); return }
    FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
        if (token.isNullOrBlank()) return@addOnSuccessListener
        val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeIf { it.isNotBlank() } ?: "android-device"
        context.getSharedPreferences("zelpx_fcm", Context.MODE_PRIVATE).edit()
            .putString("role", role).putString("device_id", deviceId).apply()
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = URL("$ZELPX_FCM_SUPABASE_URL/functions/v1/zelpx-fcm-call").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.doOutput = true
                connection.setRequestProperty("apikey", ZELPX_FCM_ANON_KEY)
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                val payload = JSONObject().put("action", "register_token")
                    .put("fcm_token", token).put("device_id", deviceId)
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val detail = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $status"
                    android.util.Log.e("ZELPX-FCM", "Token registration failed: $detail")
                }
            } catch (error: Exception) {
                android.util.Log.e("ZELPX-FCM", "Token registration failed", error)
            } finally {
                connection?.disconnect()
            }
        }.start()
    }.addOnFailureListener { android.util.Log.e("ZELPX-FCM", "Could not obtain device token", it) }
}
