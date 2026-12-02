package com.zelpx.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class ZelpxFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        getSharedPreferences("zelpx_fcm", MODE_PRIVATE).edit().putString("latest_fcm_token", token).apply()
    }
    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = message.notification?.title ?: data["title"] ?: "ZELPX — новое сообщение"
        val body = message.notification?.body ?: data["body"] ?: "У вас новое сообщение"
        val role = data["role"] ?: "customer"
        val route = if (role == "contractor") "/contractor" else "/customer"
        val intent = Intent(this, PortalActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("path", route)
            putExtra("conversation_id", data["conversation_id"] ?: "")
            putExtra("chat_role", role)
        }
        val pending = PendingIntent.getActivity(this, (data["conversation_id"] ?: "zelpx").hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel("zelpx_messages", "ZELPX — сообщения", NotificationManager.IMPORTANCE_HIGH))
        val notification = NotificationCompat.Builder(this, "zelpx_messages")
            .setSmallIcon(applicationInfo.icon).setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body)).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(pending).build()
        manager.notify((System.currentTimeMillis() and 0x7fffffff).toInt(), notification)
    }
}