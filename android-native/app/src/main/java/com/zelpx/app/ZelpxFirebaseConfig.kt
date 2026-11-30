package com.zelpx.app

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

object ZelpxFirebaseConfig {
    fun initialize(context: Context) {
        if (FirebaseApp.getApps(context).isNotEmpty()) return
        val options = FirebaseOptions.Builder()
            .setApplicationId("1:1015177858550:android:dfbf0746424e896fec8bd7")
            .setApiKey("AIzaSyCFDN3-zG5CON8IKUEcIwR1yQ_YKPXWf4k")
            .setProjectId("zelpx-af340")
            .setGcmSenderId("1015177858550")
            .build()
        FirebaseApp.initializeApp(context, options)
    }
}
