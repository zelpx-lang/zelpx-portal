package com.zelpx.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import androidx.core.app.RemoteInput
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ZelpxQuickReplyReceiver : BroadcastReceiver() {
    companion object { const val KEY_TEXT = "zelpx_quick_reply_text" }
    override fun onReceive(context: Context, intent: Intent) {
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
        val conversationId = intent.getStringExtra("conversation_id").orEmpty()
        val role = intent.getStringExtra("chat_role") ?: "customer"
        val notificationId = intent.getIntExtra("notification_id", 0)
        if (reply.isBlank() || conversationId.isBlank()) return
        val pending = goAsync()
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val prefs = context.getSharedPreferences("zelpx_fcm", Context.MODE_PRIVATE)
                val accessToken = prefs.getString("supabase_access_token", null)
                    ?: throw IllegalStateException("Откройте ZELPX и войдите в аккаунт")
                val base = "https://zsrnjkndgbchfxibxiyd.supabase.co"
                val key = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"
                connection = (URL("$base/auth/v1/user").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    connectTimeout = 12000
                    readTimeout = 12000
                }
                if (connection.responseCode !in 200..299) throw IllegalStateException("Сессия истекла. Откройте ZELPX и войдите снова.")
                val userId = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getString("id")
                connection.disconnect()
                connection = (URL("$base/rest/v1/lead_messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=minimal")
                    connectTimeout = 12000
                    readTimeout = 12000
                }
                val payload = JSONObject().put("conversation_id", conversationId)
                    .put("sender_type", role).put("sender_user_id", userId).put("message", reply)
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (connection.responseCode !in 200..299) {
                    val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(detail.ifBlank { "Не удалось отправить сообщение" })
                }
                context.getSystemService(NotificationManager::class.java).cancel(notificationId)
            } catch (e: Exception) {
                val failed = androidx.core.app.NotificationCompat.Builder(context, "zelpx_chat_alerts_v2")
                    .setSmallIcon(context.applicationInfo.icon).setContentTitle("ZELPX — ответ не отправлен")
                    .setContentText(e.message ?: "Откройте приложение и повторите").setAutoCancel(true).build()
                context.getSystemService(NotificationManager::class.java).notify(notificationId, failed)
            } finally {
                connection?.disconnect()
                pending.finish()
            }
        }.start()
    }
}
