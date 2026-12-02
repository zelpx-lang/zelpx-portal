package com.zelpx.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class NotificationReplyActivity : Activity() {
    private val conversationId by lazy { intent.getStringExtra("conversation_id").orEmpty() }
    private val role by lazy { intent.getStringExtra("chat_role") ?: "customer" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        content.addView(TextView(this).apply {
            text = intent.getStringExtra("notification_title") ?: "Новое сообщение"
            textSize = 19f
            setTextColor(0xff202020.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = intent.getStringExtra("notification_body") ?: "Вам пришло новое сообщение"
            textSize = 16f
            setTextColor(0xff444444.toInt())
            setPadding(0, (12 * density).toInt(), 0, (16 * density).toInt())
        })
        val input = EditText(this).apply {
            hint = "Написать ответ…"
            minLines = 1
            maxLines = 4
        }
        content.addView(input)
        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("Ответить", null)
            .setNegativeButton("Открыть чат", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                openChat()
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val message = input.text?.toString()?.trim().orEmpty()
                if (message.isBlank()) {
                    input.error = "Введите сообщение"
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Отправка…"
                sendReply(message) { error ->
                    runOnUiThread {
                        if (error == null) {
                            Toast.makeText(this, "Ответ отправлен", Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                            openChat()
                        } else {
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Ответить"
                            Toast.makeText(this, "Не удалось отправить: " + error.take(180), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.setOnCancelListener { finish() }
        dialog.show()
        window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun sendReply(message: String, done: (String?) -> Unit) {
        if (conversationId.isBlank()) {
            done("Не найден диалог")
            return
        }
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val prefs = getSharedPreferences("zelpx_fcm", MODE_PRIVATE)
                val token = prefs.getString("supabase_access_token", null)
                    ?: throw IllegalStateException("Откройте ZELPX и войдите в аккаунт")
                val base = "https://zsrnjkndgbchfxibxiyd.supabase.co"
                val key = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"
                conn = (URL("$base/auth/v1/user").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $token")
                    connectTimeout = 12000
                    readTimeout = 12000
                }
                if (conn.responseCode !in 200..299) throw IllegalStateException("Сессия истекла. Откройте ZELPX и войдите снова.")
                val userId = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getString("id")
                conn.disconnect()
                conn = (URL("$base/rest/v1/lead_messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=minimal")
                    connectTimeout = 12000
                    readTimeout = 12000
                }
                val payload = JSONObject()
                    .put("conversation_id", conversationId)
                    .put("sender_type", role)
                    .put("sender_user_id", userId)
                    .put("message", message)
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(detail.ifBlank { "Ошибка отправки" })
                }
                done(null)
            } catch (e: Exception) {
                done(e.message ?: "Ошибка отправки")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun openChat() {
        val route = if (role == "contractor") "/contractor.html" else "/customer"
        val next = Intent(this, PortalActivity::class.java).apply {
            putExtra("path", route)
            putExtra("conversation_id", conversationId)
            putExtra("lead_id", intent.getStringExtra("lead_id").orEmpty())
            putExtra("chat_role", role)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(next)
        finish()
    }
}
