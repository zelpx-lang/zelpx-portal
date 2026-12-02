package com.zelpx.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val ACTION_ZELPX_INCOMING_CHAT = "com.zelpx.mobile.INCOMING_CHAT"

class ZelpxFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val prefs = getSharedPreferences("zelpx_fcm", MODE_PRIVATE)
        prefs.edit().putString("latest_fcm_token", token).apply()
        val accessToken = prefs.getString("supabase_access_token", null)
        if (!accessToken.isNullOrBlank()) registerZelpxFcmToken(this, accessToken)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = message.notification?.title ?: data["title"] ?: "ZELPX — новое сообщение"
        val body = message.notification?.body ?: data["body"] ?: "У вас новое сообщение"
        val role = data["role"] ?: "customer"
        val route = if (role == "contractor") "/contractor.html" else "/customer"
        val conversationId = data["conversation_id"] ?: ""
        val leadId = data["lead_id"] ?: ""
        val intent = Intent(this, PortalActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("path", route)
            putExtra("conversation_id", conversationId)
            putExtra("lead_id", leadId)
            putExtra("chat_role", role)
            putExtra("notification_title", title)
            putExtra("notification_body", body)
        }
        sendBroadcast(Intent(ACTION_ZELPX_INCOMING_CHAT).setPackage(packageName).putExtras(intent))
        val pending = PendingIntent.getActivity(this, conversationId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel("zelpx_chat_alerts_v2", "ZELPX — новые сообщения", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Всплывающие уведомления о новых сообщениях ZELPX"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 120, 250)
            setShowBadge(true)
        })
        val notificationId = if (conversationId.isNotBlank()) conversationId.hashCode() else (System.currentTimeMillis() and 0x7fffffff).toInt()
        val replyIntent = Intent(this, ZelpxQuickReplyReceiver::class.java).apply {
            putExtra("conversation_id", conversationId)
            putExtra("chat_role", role)
            putExtra("notification_id", notificationId)
        }
        val replyPending = PendingIntent.getBroadcast(this, notificationId, replyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val remoteInput = RemoteInput.Builder(ZelpxQuickReplyReceiver.KEY_TEXT)
            .setLabel("Напишите ответ…")
            .build()
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send, "Ответить", replyPending
        ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build()
        val notification = NotificationCompat.Builder(this, "zelpx_chat_alerts_v2")
            .setSmallIcon(applicationInfo.icon).setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body)).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .addAction(replyAction)
            .setAutoCancel(true).setContentIntent(pending).build()
        manager.notify(notificationId, notification)
        announceIncomingMessageIfEnabled()
    }

    /**
     * Keep the announcement deliberately private: never read message contents aloud
     * while the phone may be locked or other people may be nearby.
     */
    private fun announceIncomingMessageIfEnabled() {
        val preferences = getSharedPreferences("zelpx_app_preferences", MODE_PRIVATE)
        if (!preferences.getBoolean("voice_alerts_enabled", true) ||
            !preferences.getBoolean("message_alerts_enabled", true)) return

        val pending = goAsync()
        val mainHandler = Handler(Looper.getMainLooper())
        val completed = AtomicBoolean(false)
        fun finishOnce() {
            if (completed.compareAndSet(false, true)) pending.finish()
        }
        // FCM grants only a short execution window. Always release it even if TTS stalls.
        mainHandler.postDelayed({ finishOnce() }, 8_000L)
        val engineRef = AtomicReference<TextToSpeech?>(null)
        try {
            val engine = TextToSpeech(applicationContext) { status ->
                val tts = engineRef.get()
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    tts?.shutdown()
                    finishOnce()
                    return@TextToSpeech
                }
                try {
                    val locale = Locale.getDefault()
                    if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
                        tts.language = locale
                    }
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { }
                        override fun onDone(utteranceId: String?) {
                            tts.shutdown()
                            finishOnce()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            tts.shutdown()
                            finishOnce()
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            tts.shutdown()
                            finishOnce()
                        }
                    })
                    tts.speak(
                        "You have a new message in ZELPX. Open the app to read it.",
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "zelpx-incoming-message"
                    )
                } catch (_: Exception) {
                    tts.shutdown()
                    finishOnce()
                }
            }
            engineRef.set(engine)
        } catch (_: Exception) {
            finishOnce()
        }
    }
}
