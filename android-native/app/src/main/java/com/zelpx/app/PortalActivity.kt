package com.zelpx.app

import android.annotation.SuppressLint
import android.content.Intent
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
import android.widget.ProgressBar
import androidx.activity.ComponentActivity

private const val ANDROID_PORTAL_HOST = "app.zelpx.com"
private const val ANDROID_PORTAL_BASE = "https://$ANDROID_PORTAL_HOST"

class PortalActivity : ComponentActivity() {
    inner class ZELPXFcmBridge {
        @JavascriptInterface fun onAuthenticated(accessToken: String) {
            registerZelpxFcmToken(this@PortalActivity, accessToken)
        }
    }
    private var web: WebView? = null
    private var progress: ProgressBar? = null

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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: "/"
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
            val role = newIntent.getStringExtra("chat_role") ?: newIntent.getStringExtra("role") ?: "customer"
            val base = Uri.parse(ANDROID_PORTAL_BASE + if (role == "contractor") "/contractor.html" else "/customer")
            web?.loadUrl(buildChatUrl(base, newIntent).toString())
        } else if (callback != null && callback.scheme == "https" &&
            callback.host in setOf("app.zelpx.com", ANDROID_PORTAL_HOST) &&
            callback.path?.startsWith("/contractor") == true) {
            web?.loadUrl(androidPortalUrl(callback).toString())
        }
    }

    override fun onBackPressed() {
        val current = web
        if (current?.canGoBack() == true) current.goBack() else super.onBackPressed()
    }

    override fun onDestroy() { web?.stopLoading(); web?.destroy(); web = null; super.onDestroy() }
}