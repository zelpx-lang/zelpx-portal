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
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.util.concurrent.Executors

private const val ANDROID_PORTAL_HOST = "app.zelpx.com"
private const val ANDROID_PORTAL_BASE = "https://$ANDROID_PORTAL_HOST"
private const val ACTION_ZELPX_INCOMING_CHAT = "com.zelpx.mobile.INCOMING_CHAT"
private const val ZELPX_GOOGLE_WEB_CLIENT_ID = "1015177858550-pck7mfupdjkkmqm5ht3ag9p382ej4d5h.apps.googleusercontent.com"

class PortalActivity : ComponentActivity() {
    private val nativeAuth by lazy { NativeAuthRepository(this) }
    private val authExecutor = Executors.newSingleThreadExecutor()
    private fun notifyGoogleSignInError(message: String) {
        val safe = org.json.JSONObject.quote(message)
        runOnUiThread { web?.evaluateJavascript("window.zelpxNativeGoogleError && window.zelpxNativeGoogleError(" + safe + ")", null) }
    }
    private fun startNativeGoogleSignIn(role: String) {
        val manager = CredentialManager.create(this)
        val option = GetGoogleIdOption.Builder().setServerClientId(ZELPX_GOOGLE_WEB_CLIENT_ID).setFilterByAuthorizedAccounts(false).setAutoSelectEnabled(false).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        manager.getCredentialAsync(this, request, null, mainExecutor, object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
            override fun onResult(result: GetCredentialResponse) {
                val token = try {
                    val credential = result.credential
                    if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) GoogleIdTokenCredential.createFrom(credential.data).idToken else throw IllegalStateException("Google did not return a valid sign-in token.")
                } catch (e: Exception) { notifyGoogleSignInError(e.message ?: "Google sign-in failed."); return }
                authExecutor.execute {
                    val outcome = runCatching {
                        nativeAuth.signInWithProviderToken("google", token)
                        val actualRole = nativeAuth.currentProfileRole()
                        if (actualRole == "admin") throw IllegalStateException("Administrator accounts can only use the administrator website.")
                        if (role != actualRole) throw IllegalStateException("This Google account is registered as a " + actualRole + " account. Choose the matching sign-in option.")
                        if (actualRole == "contractor") nativeAuth.syncContractorSignupMetadata()
                        Pair(nativeAuth.currentAccessToken() ?: error("Missing access token"), nativeAuth.currentRefreshToken() ?: error("Missing refresh token"))
                    }
                    runOnUiThread {
                        outcome.onSuccess { pair ->
                            val access = org.json.JSONObject.quote(pair.first)
                            val refresh = org.json.JSONObject.quote(pair.second)
                            val destination = if (role == "contractor") "/contractor" else "/"
                            val js = "(async function(){try{await window.zelpxDb.auth.setSession({access_token:" + access + ",refresh_token:" + refresh + "});localStorage.removeItem('zelpx.oauth.pending');sessionStorage.removeItem('zelpx.oauth.pending');window.location.replace('" + destination + "');}catch(e){console.error(e);alert('Could not finish Google sign-in. Please try again.')}})();"
                            web?.evaluateJavascript(js, null)
                        }.onFailure { notifyGoogleSignInError(it.message ?: "Google sign-in failed.") }
                    }
                }
            }
            override fun onError(error: GetCredentialException) { notifyGoogleSignInError(error.message ?: "Google sign-in was cancelled.") }
        })
    }

    inner class ZELPXFcmBridge {
        @JavascriptInterface fun signInWithGoogle(role: String) { if (role == "customer" || role == "contractor") runOnUiThread { startNativeGoogleSignIn(role) } else notifyGoogleSignInError("Choose an account type first.") }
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
                    val item = LinearLayout(this@PortalActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = if (mine) android.view.Gravity.END else android.view.Gravity.START
                    }
                    val bubble = TextView(this@PortalActivity).apply {
                        text = messageText
                        textSize = 17f
                        setTextColor(if (mine) android.graphics.Color.WHITE else android.graphics.Color.rgb(35, 35, 35))
                        setPadding((14 * density).toInt(), (11 * density).toInt(), (14 * density).toInt(), (11 * density).toInt())
                        maxWidth = (280 * density).toInt()
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(if (mine) android.graphics.Color.rgb(244, 90, 18) else android.graphics.Color.rgb(239, 236, 231))
                            cornerRadii = if (mine) floatArrayOf(22* density,22* density,22*density,22*density,5*density,5*density,22*density,22*density) else floatArrayOf(22*density,22*density,22*density,22*density,22*density,22*density,5*density,5*density)
                        }
                    }
                    item.addView(bubble)
                    val time = TextView(this@PortalActivity).apply {
                        val stamp = row.optString("created_at")
                        text = runCatching { java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date.from(java.time.Instant.parse(stamp))) }.getOrDefault("")
                        textSize = 12f
                        setTextColor(android.graphics.Color.rgb(135, 130, 124))
                        setPadding((10 * density).toInt(), (3 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
                    }
                    item.addView(time)
                    val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * density).toInt() }
                    container.addView(item, params)
                }
                quickReplyScroll?.post { quickReplyScroll?.fullScroll(View.FOCUS_DOWN) }
            }
        }
        @JavascriptInterface fun onQuickReplyHeader(json: String) {
            runOnUiThread {
                val data = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return@runOnUiThread
                quickReplyHeaderTitle?.text = data.optString("title", "Contractor")
                val parts = data.optString("subtitle", "").split("\\n", limit = 2)
                quickReplyHeaderPhone?.text = parts.getOrNull(0).orEmpty()
                quickReplyHeaderService?.text = parts.getOrNull(1).orEmpty()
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
    private var quickReplyHeaderPhone: TextView? = null
    private var quickReplyHeaderService: TextView? = null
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
        if (isFinishing || isDestroyed || quickReplyDialog?.isShowing == true) return
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val orange = android.graphics.Color.rgb(244, 90, 18)
        val dark = android.graphics.Color.rgb(35, 31, 28)
        val muted = android.graphics.Color.rgb(125, 120, 114)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.WHITE)
                cornerRadius = 30 * density
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val avatar = TextView(this).apply {
            text = if (role == "contractor") "C" else "Z"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(orange)
            }
        }
        header.addView(avatar, LinearLayout.LayoutParams(dp(58), dp(58)))
        val headerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        val headerTitle = TextView(this).apply {
            text = title
            textSize = 20f
            setTextColor(dark)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val headerPhone = TextView(this).apply {
            text = if (role == "contractor") "Loading customer details…" else (pendingNotificationBody ?: "")
            textSize = 16f
            setTextColor(dark)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
        }
        val headerService = TextView(this).apply {
            text = ""
            textSize = 15f
            setTextColor(muted)
            setPadding(0, dp(3), 0, 0)
        }
        headerText.addView(headerTitle)
        headerText.addView(headerPhone)
        headerText.addView(headerService)
        header.addView(headerText, LinearLayout.LayoutParams(0, -2, 1f))
        val close = android.widget.Button(this).apply {
            text = "×"
            textSize = 25f
            setTextColor(dark)
            isAllCaps = false
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.WHITE)
                cornerRadius = 18 * density
                setStroke(dp(1), android.graphics.Color.rgb(225, 222, 218))
            }
            minWidth = dp(52); minimumWidth = dp(52)
            minHeight = dp(52); minimumHeight = dp(52)
            setPadding(0, 0, 0, 0)
        }
        header.addView(close, LinearLayout.LayoutParams(dp(56), dp(56)))
        content.addView(header)
        quickReplyHeaderTitle = headerTitle
        quickReplyHeaderBody = headerPhone
        quickReplyHeaderPhone = headerPhone
        quickReplyHeaderService = headerService

        val divider = View(this).apply { setBackgroundColor(android.graphics.Color.rgb(225, 222, 218)) }
        val dividerParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(16); bottomMargin = dp(10)
        }
        content.addView(divider, dividerParams)
        val today = TextView(this).apply {
            text = "Today"
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(2), 0, dp(14))
        }
        content.addView(today)

        val history = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(8))
        }
        val historyScroll = android.widget.ScrollView(this).apply {
            addView(history)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        content.addView(historyScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        quickReplyMessages = history
        quickReplyScroll = historyScroll

        val footerDivider = View(this).apply { setBackgroundColor(android.graphics.Color.rgb(225, 222, 218)) }
        content.addView(footerDivider, LinearLayout.LayoutParams(-1, dp(1)))
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val input = EditText(this).apply {
            hint = "Write a message"
            textSize = 17f
            minLines = 1
            maxLines = 3
            setSingleLine(false)
            setPadding(dp(14), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.WHITE)
                cornerRadius = 22 * density
                setStroke(dp(2), orange)
            }
        }
        footer.addView(input, LinearLayout.LayoutParams(0, dp(58), 1f))
        val send = android.widget.Button(this).apply {
            text = "Send"
            textSize = 15f
            isAllCaps = false
            setTextColor(android.graphics.Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(orange)
                cornerRadius = 22 * density
            }
            minWidth = dp(92); minimumWidth = dp(92)
            minHeight = dp(58); minimumHeight = dp(58)
            setPadding(dp(10), 0, dp(10), 0)
        }
        val sendParams = LinearLayout.LayoutParams(dp(100), dp(58)).apply { leftMargin = dp(10) }
        footer.addView(send, sendParams)
        content.addView(footer)
        quickReplyInput = input
        quickReplySendButton = send

        val dialog = android.app.AlertDialog.Builder(this).setView(content).create()
        quickReplyDialog = dialog
        close.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            if (quickReplyDialog === dialog) quickReplyDialog = null
            quickReplyMessages = null
            quickReplyScroll = null
            quickReplyHeaderTitle = null
            quickReplyHeaderBody = null
            quickReplyHeaderPhone = null
            quickReplyHeaderService = null
            quickReplyInput = null
            quickReplySendButton = null
        }
        send.setOnClickListener {
            val message = input.text?.toString()?.trim().orEmpty()
            if (message.isBlank()) { input.error = "Enter a message"; return@setOnClickListener }
            val c = org.json.JSONObject.quote(conversationId)
            val r = org.json.JSONObject.quote(role)
            val m = org.json.JSONObject.quote(message)
            val js = "(async function(){try{var n=0;while((!window.zelpxDb||!window.zelpxDb.auth)&&n++<60)await new Promise(function(r){setTimeout(r,500)});if(!window.zelpxDb)throw new Error('Chat is still loading');var u=await window.zelpxDb.auth.getUser();if(!u.data||!u.data.user)throw new Error('Please sign in to ZELPX');var x=await window.zelpxDb.from('lead_messages').insert({conversation_id:" + c + ",sender_type:" + r + ",sender_user_id:u.data.user.id,message:" + m + "});if(x.error)throw x.error;window.ZELPXNative.onQuickReplySent()}catch(e){window.ZELPXNative.onQuickReplyError(e.message||'Could not send message')}})();"
            web?.evaluateJavascript(js, null)
            send.isEnabled = false
            send.text = "Sending…"
        }
        refreshQuickReplyHeader()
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
        val js = "(async function(){try{var n=0;while((!window.zelpxDb||!window.zelpxDb.from)&&n++<120)await new Promise(function(r){setTimeout(r,500)});if(!window.zelpxDb)throw new Error('Customer data connection is not ready');var db=window.zelpxDb;var cv=await db.from('lead_conversations').select('lead_id').eq('id',$c).maybeSingle();if(cv.error)throw cv.error;if(!cv.data)throw new Error('Conversation not found');var leadId=cv.data.lead_id;var contactResult=await db.rpc('get_purchased_lead_contact',{p_lead_id:leadId});if(contactResult.error)throw contactResult.error;var contact=Array.isArray(contactResult.data)?contactResult.data[0]:contactResult.data;if(!contact)throw new Error('Purchased customer contact is unavailable');var service=contact.service_category||((contact.package_services&&contact.package_services.join(', '))||'Service');var phone=contact.phone||'Phone not available';window.ZELPXNative.onQuickReplyHeader(JSON.stringify({title:'From customer',subtitle:phone+'\\n'+service}));}catch(e){console.warn('Could not refresh customer details',e);if(window.ZELPXNative)window.ZELPXNative.onQuickReplyHeader(JSON.stringify({title:'From customer',subtitle:'Customer details unavailable — '+(e.message||'Please reopen chat')}));}})();"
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