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
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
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
    private val orange = Color.rgb(244, 111, 32)
    private val dark = Color.rgb(28, 31, 35)
    private val muted = Color.rgb(105, 111, 119)

    private enum class Role(val label: String, val path: String, val detail: String) {
        CUSTOMER("Customer", "/customer", "Post a home project and connect with professionals"),
        CONTRACTOR("Contractor", "/contractor", "Find service requests and grow your business"),
        ADMIN("Admin", "/admin", "Secure administration access")
    }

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
        showRoles()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = browser
                if (current != null && current.canGoBack()) current.goBack()
                else if (current != null) showRoles()
                else finish()
            }
        })
    }

    private fun showRoles() {
        destroyBrowser()
        root.removeAllViews()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(36), dp(24), dp(24))
            setBackgroundColor(Color.WHITE)
        }
        page.addView(TextView(this).apply {
            text = "ZELPX"; textSize = 38f; setTextColor(orange)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD); gravity = Gravity.CENTER
        }, matchWrap())
        page.addView(TextView(this).apply {
            text = "Home services,\nsimplified."; textSize = 27f; setTextColor(dark)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(8))
        }, matchWrap())
        page.addView(TextView(this).apply {
            text = "Choose how you want to use ZELPX"; textSize = 15f
            setTextColor(muted); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(26))
        }, matchWrap())
        page.addView(roleCard(Role.CUSTOMER), matchWrap(dp(14)))
        page.addView(roleCard(Role.CONTRACTOR), matchWrap(dp(14)))
        page.addView(Button(this).apply {
            text = "Admin sign in"; isAllCaps = false; setTextColor(muted)
            setBackgroundColor(Color.TRANSPARENT); setOnClickListener { openRole(Role.ADMIN) }
        }, matchWrap(dp(18)))
        page.addView(TextView(this).apply {
            text = "Trusted connections for home projects"; textSize = 12f
            setTextColor(muted); gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0)
        }, matchWrap())
        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true; addView(page) }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
    }

    private fun roleCard(role: Role): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.WHITE); setCornerRadius(dp(16).toFloat())
                setStroke(dp(1), Color.rgb(232, 234, 237))
            }
            elevation = dp(2).toFloat()
            isClickable = true; isFocusable = true
            setOnClickListener { openRole(role) }
        }
        card.addView(TextView(this).apply {
            text = role.label; textSize = 19f; setTextColor(dark); typeface = Typeface.DEFAULT_BOLD
        }, matchWrap())
        card.addView(TextView(this).apply {
            text = role.detail; textSize = 13f; setTextColor(muted); setPadding(0, dp(5), 0, 0)
        }, matchWrap())
        card.addView(TextView(this).apply {
            text = "CONTINUE  ›"; textSize = 12f; setTextColor(orange)
            typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(12), 0, 0)
        }, matchWrap())
        return card
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openRole(role: Role) {
        destroyBrowser()
        root.removeAllViews()
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(10), dp(6))
        }
        toolbar.addView(TextView(this).apply {
            text = "ZELPX"; textSize = 20f; setTextColor(orange)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        toolbar.addView(Button(this).apply {
            text = "Switch role"; isAllCaps = false; textSize = 13f
            setOnClickListener { showRoles() }
        }, LinearLayout.LayoutParams(-2, -2))
        shell.addView(toolbar, matchWrap())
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
                progress?.progress = 100; progress?.visibility = View.GONE; CookieManager.getInstance().flush()
            }
        }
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
