package com.zelpx.app

import android.content.Context
import android.provider.Settings
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val ZELPX_SUPABASE_URL = "https://zsrnjkndgbchfxibxiyd.supabase.co"
private const val ZELPX_SUPABASE_KEY = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"

fun registerZelpxFcmToken(context: Context, accessToken: String) {
    if (accessToken.isBlank()) return
    context.getSharedPreferences("zelpx_fcm", Context.MODE_PRIVATE)
        .edit().putString("supabase_access_token", accessToken).apply()
    FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
        val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "android"
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = URL("$ZELPX_SUPABASE_URL/functions/v1/zelpx-fcm-call").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.doOutput = true
                connection.setRequestProperty("apikey", ZELPX_SUPABASE_KEY)
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
                connection.setRequestProperty("Content-Type", "application/json")
                val payload = JSONObject().put("action", "register_token").put("fcm_token", token).put("device_id", deviceId)
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (connection.responseCode !in 200..299) connection.errorStream?.close()
            } catch (_: Exception) {
            } finally {
                connection?.disconnect()
            }
        }.start()
    }
}