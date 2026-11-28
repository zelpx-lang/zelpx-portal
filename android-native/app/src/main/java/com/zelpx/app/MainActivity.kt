package com.zelpx.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private var browser: WebView? = null
    private var progress: ProgressBar? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val notificationPermission = registerForActivityResult(RequestPermission()) { }
    private val orange = Color.rgb(244, 111, 32)
    private val dark = Color.rgb(28, 31, 35)
    private val muted = Color.rgb(105, 111, 119)

    private enum class Role(val path: String) { HOME("/") }

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val cb = fileCallback ?: return@registerForActivityResult
        fileCallback = null
        val data = result.data
        val uris = if (result.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            when {
                clip != null -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                data.data != null -> arrayOf(data.data!!)
                else -> null
            }
        } else null
        cb.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root = FrameLayout(this)
        setContentView(root)
        openRole(Role.HOME)
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = browser
                if (current != null && current.canGoBack()) current.goBack()
                else if (current != null) finish()
                else finish()
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openRole(role: Role) {
        destroyBrowser()
        root.removeAllViews()
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        progress = bar
        shell.addView(bar, LinearLayout.LayoutParams(-1, dp(3)))

        val web = WebView(this)
        browser = web
        CookieManager.getInstance().apply {
            setAcceptCookie(true); setAcceptThirdPartyCookies(web, true)
        }
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            loadsImagesAutomatically = true; javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false); cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false; allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = "$userAgentString ZELPX-Android/Unified"
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val host = uri.host?.lowercase()
                if (uri.scheme == "https" && (host == "app.zelpx.com" || host == "zelpx.com" || host == "www.zelpx.com")) return false
                if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto" || uri.scheme == "tel") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    return true
                }
                return true
            }
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progress?.visibility = View.VISIBLE; progress?.progress = 5
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                progress?.progress = 100
                progress?.visibility = View.GONE
                CookieManager.getInstance().flush()
                val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
                if (host == "app.zelpx.com" || host == "zelpx.com" || host == "www.zelpx.com") {
                    val js = "(function(){var n=0;function bind(){if(window.zelpxDb&&window.zelpxDb.auth){window.zelpxDb.auth.getSession().then(function(r){if(r.data&&r.data.session&&window.ZELPXNative){window.ZELPXNative.onAuthenticated(r.data.session.access_token);}});window.zelpxDb.auth.onAuthStateChange(function(e,s){if(s&&window.ZELPXNative){window.ZELPXNative.onAuthenticated(s.access_token);}});}else if(n++<30){setTimeout(bind,500);}}bind();})();"
                    view?.evaluateJavascript(js, null)
                }
            }
        }
        web.addJavascriptInterface(object { @JavascriptInterface fun onAuthenticated(accessToken: String) { if (accessToken.isNotBlank()) registerZelpxFcmToken(this@MainActivity, accessToken) } }, "ZELPXNative")
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, value: Int) {
                progress?.progress = value; progress?.visibility = if (value >= 100) View.GONE else View.VISIBLE
            }
            override fun onShowFileChooser(
                webView: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val intent = runCatching { params?.createIntent() }.getOrNull()
                    ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
                return try { picker.launch(intent); true } catch (_: Exception) {
                    fileCallback = null; false
                }
            }
        }
        shell.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(shell, FrameLayout.LayoutParams(-1, -1))
        web.loadUrl("https://app.zelpx.com" + role.path)
    }

    private fun destroyBrowser() {
        fileCallback?.onReceiveValue(null); fileCallback = null
        browser?.apply { stopLoading(); destroy() }
        browser = null; progress = null
    }

    override fun onDestroy() { destroyBrowser(); super.onDestroy() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun matchWrap(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = top }
}
