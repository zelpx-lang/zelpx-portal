package com.zelpx.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.media.AudioAttributes
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class ZelpxFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        getSharedPreferences("zelpx_fcm", MODE_PRIVATE).edit()
            .putString("latest_fcm_token", token).apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: "New ZELPX message"
        val body = message.notification?.body ?: "You have a new message."
        val role = getSharedPreferences("zelpx_fcm", MODE_PRIVATE)
            .getString("role", "contractor") ?: "contractor"
        val leadId = message.data["lead_id"].orEmpty()
        val route = if (role == "customer") "/customer" else "/contractor.html"
        val path = if (leadId.isNotBlank()) "$route?open_lead=$leadId" else route
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("zelpx_notification_path", path)
        }
        val pendingIntent = PendingIntent.getActivity(
            this, (message.data["message_id"] ?: System.currentTimeMillis().toString()).hashCode(),
            openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = getSharedPreferences("zelpx_app_settings", MODE_PRIVATE)
            .getBoolean("sound_alerts", true)
        val channelId = if (soundEnabled) "zelpx_messages_sound" else "zelpx_messages_silent"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Chat messages", NotificationManager.IMPORTANCE_HIGH)
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (soundEnabled) {
                channel.setSound(Settings.System.DEFAULT_NOTIFICATION_URI, audioAttributes)
            } else {
                channel.setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        NotificationManagerCompat.from(this).notify(
            (message.data["message_id"] ?: System.currentTimeMillis().toString()).hashCode(), notification
        )
    }
}
