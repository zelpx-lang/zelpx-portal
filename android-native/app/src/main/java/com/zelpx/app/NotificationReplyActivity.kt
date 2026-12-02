package com.zelpx.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class NotificationReplyActivity : Activity() {
    private val conversationId get() = intent.getStringExtra("conversation_id").orEmpty()
    private val role get() = intent.getStringExtra("chat_role") ?: "customer"
    private lateinit var replyButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.55f)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.setGravity(Gravity.CENTER)
        window.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)

        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(18).toFloat()
            }
            elevation = dp(12).toFloat()
        }
        card.addView(TextView(this).apply {
            text = intent.getStringExtra("notification_title") ?: "Новое сообщение"
            textSize = 19f
            setTextColor(Color.rgb(25,25,25))
            setTypeface(typeface, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = intent.getStringExtra("notification_body") ?: "Вам пришло новое сообщение"
            textSize = 15f
            setTextColor(Color.rgb(75,75,75))
            setPadding(0, dp(10), 0, dp(14))
        })
        val input = EditText(this).apply {
            hint = "Написать ответ…"
            minLines = 1
            maxLines = 4
            textSize = 16f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(247,247,247))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.rgb(220,220,220))
            }
        }
        card.addView(input, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(this).apply {
            gravity = Gravity.END
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        val open = Button(this).apply {
            text = "Открыть чат"
            isAllCaps = false
            setOnClickListener { openChat() }
        }
        replyButton = Button(this).apply {
            text = "Ответить"
            isAllCaps = false
            setOnClickListener {
                val value = input.text?.toString()?.trim().orEmpty()
                if (value.isBlank()) { input.error = "Введите сообщение"; return@setOnClickListener }
                isEnabled = false
                text = "Отправка…"
                sendReply(value) { error ->
                    runOnUiThread {
                        if (error == null) {
                            Toast.makeText(this@NotificationReplyActivity, "Ответ отправлен", Toast.LENGTH_SHORT).show()
                            openChat()
                        } else {
                            isEnabled = true
                            text = "Ответить"
                            Toast.makeText(this@NotificationReplyActivity, "Не удалось отправить: " + error.take(160), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        actions.addView(open)
        actions.addView(replyButton)
        card.addView(actions)
        setContentView(card)
        window.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun sendReply(message: String, done: (String?) -> Unit) {
        if (conversationId.isBlank()) { done("Не найден диалог"); return }
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val token = getSharedPreferences("zelpx_fcm", MODE_PRIVATE)
                    .getString("supabase_access_token", null)
                    ?: throw IllegalStateException("Откройте ZELPX и войдите в аккаунт")
                val base = "https://zsrnjkndgbchfxibxiyd.supabase.co"
                val key = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"
                conn = (URL("$base/auth/v1/user").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $token")
                    connectTimeout = 12000; readTimeout = 12000
                }
                if (conn.responseCode !in 200..299) throw IllegalStateException("Сессия истекла. Войдите в ZELPX снова.")
                val userId = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getString("id")
                conn.disconnect()
                conn = (URL("$base/rest/v1/lead_messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true
                    setRequestProperty("apikey", key)
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=minimal")
                    connectTimeout = 12000; readTimeout = 12000
                }
                val payload = JSONObject().put("conversation_id", conversationId)
                    .put("sender_type", role).put("sender_user_id", userId).put("message", message)
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(detail.ifBlank { "Ошибка отправки" })
                }
                done(null)
            } catch (e: Exception) { done(e.message ?: "Ошибка отправки") }
            finally { conn?.disconnect() }
        }.start()
    }

    private fun openChat() {
        val route = if (role == "contractor") "/contractor.html" else "/customer"
        startActivity(Intent(this, PortalActivity::class.java).apply {
            putExtra("path", route); putExtra("conversation_id", conversationId)
            putExtra("lead_id", intent.getStringExtra("lead_id").orEmpty())
            putExtra("chat_role", role)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
        finish()
    }
}
