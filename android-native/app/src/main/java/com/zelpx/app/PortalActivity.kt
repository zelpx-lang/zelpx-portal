package com.zelpx.app

import android.annotation.SuppressLint
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.JavascriptInterface
import android.os.Build
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.ProgressBar
import androidx.activity.ComponentActivity

private const val ANDROID_PORTAL_HOST = "app.zelpx.com"
private const val ANDROID_PORTAL_BASE = "https://$ANDROID_PORTAL_HOST"
private const val ACTION_ZELPX_INCOMING_CHAT = "com.zelpx.mobile.INCOMING_CHAT"

class PortalActivity : ComponentActivity() {
    inner class ZELPXFcmBridge {
        @JavascriptInterface fun onAuthenticated(accessToken: String) {
            registerZelpxFcmToken(this@PortalActivity, accessToken)
        }
        @JavascriptInterface fun onQuickReplySent() {
            runOnUiThread {
                quickReplyInput?.setText("")
                quickReplySendButton?.isEnabled = true
                quickReplySendButton?.text = "Send"
                Toast.makeText(this@PortalActivity, "Message sent", Toast.LENGTH_SHORT).show()
                refreshQuickReplyHistory()
            }
        }
        @JavascriptInterface fun onQuickReplyHistory(json: String) {
            runOnUiThread {
                val rows = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return@runOnUiThread
                val container = quickReplyMessages ?: return@runOnUiThread
                container.removeAllViews()
                if (rows.length() == 0) {
                    container.addView(TextView(this@PortalActivity).apply {
                        text = "No messages yet"
                        textSize = 17f
                        setTextColor(android.graphics.Color.DKGRAY)
                    })
                }
                val density = resources.displayMetrics.density
                val myRole = pendingNotificationRole ?: "customer"
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val messageText = row.optString("message")
                    if (messageText.isBlank()) continue
                    val mine = row.optString("sender_type") == myRole
                    val bubble = TextView(this@PortalActivity).apply {
                        text = messageText
                        textSize = 17f
                        setTextColor(if (mine) android.graphics.Color.WHITE else android.graphics.Color.rgb(35, 35, 35))
                        setPadding((12 * density).toInt(), (9 * density).toInt(), (12 * density).toInt(), (9 * density).toInt())
                        maxWidth = (260 * density).toInt()
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(if (mine) android.graphics.Color.rgb(244, 90, 18) else android.graphics.Color.rgb(239, 236, 231))
                            cornerRadius = 14 * density
                        }
                    }
                    val params = LinearLayout.LayoutParams(-2, -2).apply {
                        gravity = if (mine) android.view.Gravity.END else android.view.Gravity.START
                        bottomMargin = (8 * density).toInt()
                    }
                    container.addView(bubble, params)
                }
                quickReplyScroll?.post { quickReplyScroll?.fullScroll(View.FOCUS_DOWN) }
            }
        }
        @JavascriptInterface fun onQuickReplyHeader(json: String) {
            runOnUiThread {
                val data = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return@runOnUiThread
                quickReplyHeaderTitle?.text = data.optString("title", "Contractor")
                quickReplyHeaderBody?.text = data.optString("subtitle", "")
            }
        }
        @JavascriptInterface fun onQuickReplyError(message: String) {
            runOnUiThread {
                quickReplySendButton?.isEnabled = true
                quickReplySendButton?.text = "Send"
                Toast.makeText(this@PortalActivity, "Error: " + message.take(140), Toast.LENGTH_LONG).show()
            }
        }
    }
    private var web: WebView? = null
    private var progress: ProgressBar? = null
    private var pendingNotificationTitle: String? = null
    private var pendingNotificationBody: String? = null
    private var pendingNotificationConversation: String? = null
    private var pendingNotificationRole: String? = null
    private var quickReplyDialog: android.app.AlertDialog? = null
    private var quickReplyMessages: LinearLayout? = null
    private var quickReplyScroll: android.widget.ScrollView? = null
    private var quickReplyHeaderTitle: TextView? = null
    private var quickReplyHeaderBody: TextView? = null
    private var quickReplyInput: EditText? = null
    private var quickReplySendButton: android.widget.Button? = null
    private var chatReceiverRegistered = false
    private val incomingChatReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, incoming: Intent?) {
            if (incoming == null) return
            prepareNotificationPopup(incoming)
            scheduleNotificationQuickReply()
        }
    }

    private fun ensureChatNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("zelpx_chat_alerts_v2", "ZELPX — новые сообщения", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Всплывающие уведомления о новых сообщениях ZELPX"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 120, 250)
                setShowBadge(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildChatUrl(base: Uri, source: Intent): Uri {
        val role = source.getStringExtra("chat_role") ?: source.getStringExtra("role")
            ?: if (base.path?.startsWith("/contractor") == true) "contractor" else "customer"
        val leadId = source.getStringExtra("lead_id")
        val conversationId = source.getStringExtra("conversation_id")
        val targetPath = if (role == "contractor") "/contractor.html" else "/customer"
        val builder = base.buildUpon().scheme("https").authority(ANDROID_PORTAL_HOST).path(targetPath).clearQuery()
        if (!leadId.isNullOrBlank()) builder.appendQueryParameter("open_lead", leadId)
        if (!conversationId.isNullOrBlank()) builder.appendQueryParameter("conversation_id", conversationId)
        return builder.build()
    }

    private fun prepareNotificationPopup(source: Intent) {
        pendingNotificationTitle = source.getStringExtra("notification_title") ?: "New message"
        pendingNotificationBody = source.getStringExtra("notification_body") ?: "You have a new message"
        pendingNotificationConversation = source.getStringExtra("conversation_id")
        activeQuickReplyConversation = pendingNotificationConversation
        val routeHint = (source.getStringExtra("path") ?: "") + " " + (web?.url ?: "")
        val explicitRole = source.getStringExtra("chat_role") ?: source.getStringExtra("role")
        pendingNotificationRole = when (explicitRole?.lowercase()) {
            "contractor", "customer" -> explicitRole.lowercase()
            else -> if (routeHint.contains("contractor", ignoreCase = true)) "contractor" else "customer"
        }
    }

    private fun showNotificationQuickReply() {
        val conversationId = pendingNotificationConversation ?: return
        val role = pendingNotificationRole ?: "customer"
        val title = if (role == "contractor") "From customer" else "From contractor"
        val body = if (role == "contractor") "Loading customer details…" else (pendingNotificationBody ?: "")
        if (isFinishing || isDestroyed || quickReplyDialog?.isShowing == true) return
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.WHITE)
                cornerRadius = 28 * density
            }
        }
        val headerTitle = TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(android.graphics.Color.rgb(30, 30, 30))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val headerBody = TextView(this).apply {
            text = body
            textSize = 16f
            setTextColor(android.graphics.Color.DKGRAY)
            setPadding(0, (5 * density).toInt(), 0, (12 * density).toInt())
        }
        content.addView(headerTitle)
        content.addView(headerBody)
        quickReplyHeaderTitle = headerTitle
        quickReplyHeaderBody = headerBody
        val input = EditText(this).apply { hint = "Write a reply…"; minLines = 1; maxLines = 4 }
        val history = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
        }
        val historyScroll = android.widget.ScrollView(this).apply {
            addView(history)
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(-1, (220 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.rgb(248, 248, 248))
                cornerRadius = 12 * density
                setStroke((1 * density).toInt(), android.graphics.Color.LTGRAY)
            }
        }
        content.addView(historyScroll)
        input.setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
        content.addView(input)
        quickReplyMessages = history
        quickReplyScroll = historyScroll
        refreshQuickReplyHeader()
        quickReplyInput = input
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("Send", null)
            .setNegativeButton("Close", null)
            .create()
        dialog.setOnShowListener {
            quickReplySendButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            quickReplySendButton?.setOnClickListener {
                val message = input.text?.toString()?.trim().orEmpty()
                if (message.isBlank()) { input.error = "Enter a message"; return@setOnClickListener }
                val c = org.json.JSONObject.quote(conversationId)
                val r = org.json.JSONObject.quote(role)
                val m = org.json.JSONObject.quote(message)
                val js = "(async function(){try{var n=0;while((!window.zelpxDb||!window.zelpxDb.auth)&&n++<60)await new Promise(function(r){setTimeout(r,500)});if(!window.zelpxDb)throw new Error('Chat is still loading');var u=await window.zelpxDb.auth.getUser();if(!u.data||!u.data.user)throw new Error('Please sign in to ZELPX');var x=await window.zelpxDb.from('lead_messages').insert({conversation_id:" + c + ",sender_type:" + r + ",sender_user_id:u.data.user.id,message:" + m + "});if(x.error)throw x.error;window.ZELPXNative.onQuickReplySent()}catch(e){window.ZELPXNative.onQuickReplyError(e.message||'Could not send message')}})();"
                web?.evaluateJavascript(js, null)
                quickReplySendButton?.isEnabled = false
                quickReplySendButton?.text = "Sending…"
            }
        }
        quickReplyDialog = dialog
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val metrics = resources.displayMetrics
            setLayout((metrics.widthPixels * 0.92f).toInt(), (metrics.heightPixels * 0.78f).toInt())
        }
        refreshQuickReplyHistory()
        startQuickReplyHistoryPolling()
    }

    private fun refreshQuickReplyHeader() {
        val conversationId = pendingNotificationConversation ?: activeQuickReplyConversation ?: return
        val role = pendingNotificationRole ?: "customer"
        if (role == "customer") {
            quickReplyHeaderTitle?.text = "From Contractor"
            quickReplyHeaderBody?.text = pendingNotificationBody ?: ""
            return
        }
        val c = org.json.JSONObject.quote(conversationId)
        val js = "(async function(){try{var n=0;while((!window.zelpxDb||!window.zelpxDb.from)&&n++<120)await new Promise(function(r){setTimeout(r,500)});if(!window.zelpxDb)throw new Error('Customer data connection is not ready');var db=window.zelpxDb;var cv=await db.from('lead_conversations').select('lead_id').eq('id',$c).maybeSingle();if(cv.error)throw cv.error;if(!cv.data)throw new Error('Conversation not found');var leadId=cv.data.lead_id;var rq=await db.from('service_requests').select('user_id,service_type').eq('lead_id',leadId).order('created_at',{ascending:false}).limit(1).maybeSingle();if(rq.error)throw rq.error;var profile=null;if(rq.data&&rq.data.user_id){var pr=await db.from('profiles').select('full_name,phone').eq('id',rq.data.user_id).maybeSingle();if(pr.error)throw pr.error;profile=pr.data}var ld=await db.from('leads').select('service_category,package_services').eq('id',leadId).maybeSingle();if(ld.error)throw ld.error;var service=(rq.data&&rq.data.service_type)||(ld.data&&ld.data.service_category)||((ld.data&&ld.data.package_services&&ld.data.package_services.join(', '))||'Service');var phone=(profile&&profile.phone)||'Phone not available';window.ZELPXNative.onQuickReplyHeader(JSON.stringify({title:'From customer',subtitle:phone+'\\n'+service}));}catch(e){console.warn('Could not refresh customer details',e);if(window.ZELPXNative)window.ZELPXNative.onQuickReplyHeader(JSON.stringify({title:'From customer',subtitle:'Customer details unavailable — '+(e.message||'Please reopen chat')}));}})();"
        web?.evaluateJavascript(js, null)
    }

    private fun refreshQuickReplyHistory() {
        val conversationId = pendingNotificationConversation ?: activeQuickReplyConversation ?: return
        val c = org.json.JSONObject.quote(conversationId)
        val js = "(async function(){try{var n=0;while(!window.zelpxDb&&n++<30)await new Promise(function(r){setTimeout(r,300)});if(!window.zelpxDb)return;var q=await window.zelpxDb.from('lead_messages').select('sender_type,message,created_at').eq('conversation_id',$c).order('created_at',{ascending:true}).limit(100);if(q.error)throw q.error;window.ZELPXNative.onQuickReplyHistory(JSON.stringify(q.data||[]))}catch(e){window.ZELPXNative.onQuickReplyError(e.message||'Не удалось загрузить переписку')}})();"
        web?.evaluateJavascript(js, null)
    }

    private var activeQuickReplyConversation: String? = null
    private fun startQuickReplyHistoryPolling() {
        val conversationId = pendingNotificationConversation ?: activeQuickReplyConversation ?: return
        activeQuickReplyConversation = conversationId
        window.decorView.postDelayed(object : Runnable {
            override fun run() {
                if (quickReplyDialog?.isShowing != true || activeQuickReplyConversation != conversationId) return
                refreshQuickReplyHistory()
                window.decorView.postDelayed(this, 3000)
            }
        }, 3000)
    }

    private fun isZelpxPortalHost(host: String?): Boolean {
        return host?.lowercase() in setOf(
            ANDROID_PORTAL_HOST,
            "app.zelpx.com",
            "zelpx.com",
            "www.zelpx.com",
            "zelpx-portal.vercel.app",
            "zelpx-portal-git-android-voice-background-alerts-zelpx.vercel.app"
        )
    }

    private fun androidPortalUrl(uri: Uri): Uri {
        val host = uri.host?.lowercase()
        return if (isZelpxPortalHost(host) && host != ANDROID_PORTAL_HOST) {
            uri.buildUpon().scheme("https").authority(ANDROID_PORTAL_HOST).build()
        } else uri
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onStart() {
        super.onStart()
        if (!chatReceiverRegistered) {
            val filter = IntentFilter(ACTION_ZELPX_INCOMING_CHAT)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(incomingChatReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                registerReceiver(incomingChatReceiver, filter)
            }
            chatReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (chatReceiverRegistered) {
            unregisterReceiver(incomingChatReceiver)
            chatReceiverRegistered = false
        }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: "/"
        if (intent.hasExtra("conversation_id")) prepareNotificationPopup(intent)
        ensureChatNotificationChannel()
        val requestedUri = intent.data ?: Uri.parse(ANDROID_PORTAL_BASE + path)
        val initialUrl = buildChatUrl(requestedUri, intent).toString()
        val root = FrameLayout(this)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        progress = bar
        root.addView(bar, FrameLayout.LayoutParams(-1, 4))
        val view = WebView(this)
        view.addJavascriptInterface(ZELPXFcmBridge(), "ZELPXNative")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7312)
        web = view
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            // Keep the portal in a phone-sized layout inside the Android app.
            useWideViewPort = false
            loadWithOverviewMode = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = "$userAgentString ZELPX-Android/NativeShell"
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val normalized = androidPortalUrl(uri)
                if (normalized != uri) {
                    v.loadUrl(normalized.toString())
                    return true
                }
                if (uri.scheme == "https" && isZelpxPortalHost(uri.host)) return false
                if (uri.scheme in listOf("https", "http", "mailto", "tel")) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    return true
                }
                return true
            }
            override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                val uri = runCatching { Uri.parse(url) }.getOrNull()
                if (uri != null && androidPortalUrl(uri) != uri) {
                    v?.stopLoading()
                    v?.loadUrl(androidPortalUrl(uri).toString())
                    return
                }
                super.onPageStarted(v, url, favicon)
            }
            override fun onReceivedError(
                v: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(v, request, error)
                if (request?.isForMainFrame == true) {
                    progress?.visibility = View.GONE
                    val message = error?.description?.toString()?.take(180) ?: "Unknown connection error"
                    val safeMessage = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    v?.loadDataWithBaseURL(
                        ANDROID_PORTAL_BASE,
                        "<html><meta name='viewport' content='width=device-width,initial-scale=1'><body style='font-family:Arial;padding:24px;color:#222'><h2>ZELPX could not load</h2><p>$safeMessage</p><p>Check your internet connection and tap Reload.</p><button onclick='location.reload()' style='padding:12px 20px;background:#f36b38;color:white;border:0;border-radius:8px'>Reload</button></body></html>",
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
            }

            override fun onPageFinished(v: WebView?, url: String?) {
                progress?.visibility = View.GONE
                CookieManager.getInstance().flush()
                // Reinforce mobile hamburger navigation inside Android WebView.
                v?.evaluateJavascript("(function(){var b=document.getElementById('burger'),m=document.getElementById('menu');if(!b||!m||b.dataset.zelpxNativeMenu==='1')return;b.dataset.zelpxNativeMenu='1';function show(open){m.hidden=!open;m.style.display=open?'grid':'none';m.style.zIndex='2000';m.style.position='absolute';m.style.top='100%';m.style.right='15px';m.style.left='15px';m.style.width='auto';b.setAttribute('aria-expanded',String(open));}b.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();show(m.hidden);},true);m.addEventListener('click',function(e){if(e.target&&e.target.closest('a'))show(false);},true);})();", null)
                val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
                if (host == ANDROID_PORTAL_HOST) {
                    v?.evaluateJavascript("(function(){var n=0,last='';function bind(){if(window.zelpxDb&&window.zelpxDb.auth){window.zelpxDb.auth.getSession().then(function(r){var s=r&&r.data&&r.data.session;if(s&&s.access_token&&window.ZELPXNative){if(last!==s.access_token){last=s.access_token;window.ZELPXNative.onAuthenticated(s.access_token)}}else if(n++<120){setTimeout(bind,1000)}}).catch(function(){if(n++<120)setTimeout(bind,1000)})}else if(n++<120)setTimeout(bind,1000)}bind()})();", null)
                }
                if (host == ANDROID_PORTAL_HOST) {
                    val accessToken = intent.getStringExtra("access_token")
                    val refreshToken = intent.getStringExtra("refresh_token")
                    val js = if (!accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()) {
                        val accessJson = org.json.JSONObject.quote(accessToken)
                        val refreshJson = org.json.JSONObject.quote(refreshToken)
                        "(function(){var n=0;function bind(){if(window.zelpxDb&&window.zelpxDb.auth){window.zelpxDb.auth.setSession({access_token:$accessJson,refresh_token:$refreshJson}).catch(function(e){console.error('ZELPX Android session handoff failed',e)});}else if(n++<60)setTimeout(bind,500)}bind()})();"
                    } else {
                        "(function(){var n=0;function bind(){if(window.zelpxDb&&window.zelpxDb.auth){window.zelpxDb.auth.getSession().then(function(r){if(r.data&&r.data.session&&window.ZELPXNative)window.ZELPXNative.onAuthenticated(r.data.session.access_token)});}else if(n++<60)setTimeout(bind,500)}bind()})();"
                    }
                    v?.evaluateJavascript(js, null)
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView?, value: Int) { bar.progress = value; bar.visibility = if (value >= 100) View.GONE else View.VISIBLE }
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        view.loadUrl(initialUrl)
        // Notification reply is an in-app overlay on this PortalActivity, never a separate Activity.
        scheduleNotificationQuickReply()
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        val callback = newIntent.data
        if (callback != null && callback.scheme == "com.zelpx.mobile" && callback.host == "auth") {
            val resumeUrl = Uri.Builder()
                .scheme("https")
                .authority(ANDROID_PORTAL_HOST)
                .path("/contractor")
                .encodedQuery(callback.encodedQuery)
                .encodedFragment(callback.encodedFragment)
                .build()
            web?.loadUrl(resumeUrl.toString())
        } else if (newIntent.hasExtra("conversation_id") || newIntent.hasExtra("lead_id")) {
            if (newIntent.hasExtra("conversation_id")) prepareNotificationPopup(newIntent)
            val role = newIntent.getStringExtra("chat_role") ?: newIntent.getStringExtra("role") ?: "customer"
            val base = Uri.parse(ANDROID_PORTAL_BASE + if (role == "contractor") "/contractor.html" else "/customer")
            web?.loadUrl(buildChatUrl(base, newIntent).toString())
            // Keep the reply popup queued until this Activity is resumed and its window is attached.
            scheduleNotificationQuickReply()
        } else if (callback != null && callback.scheme == "https" &&
            callback.host in setOf("app.zelpx.com", ANDROID_PORTAL_HOST) &&
            callback.path?.startsWith("/contractor") == true) {
            web?.loadUrl(androidPortalUrl(callback).toString())
        }
    }

    private fun scheduleNotificationQuickReply() {
        if (pendingNotificationConversation.isNullOrBlank()) return
        window.decorView.post {
            if (isFinishing || isDestroyed || quickReplyDialog?.isShowing == true) return@post
            showNotificationQuickReply()
            // Only consume the notification after the popup was actually displayed.
            if (quickReplyDialog?.isShowing == true) pendingNotificationConversation = null
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        scheduleNotificationQuickReply()
    }

    override fun onBackPressed() {
        val current = web
        if (current?.canGoBack() == true) current.goBack() else super.onBackPressed()
    }

    override fun onDestroy() { web?.stopLoading(); web?.destroy(); web = null; super.onDestroy() }
}