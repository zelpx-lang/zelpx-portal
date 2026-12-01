package com.zelpx.app

import android.annotation.SuppressLint
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.browser.customtabs.CustomTabsIntent
import java.util.concurrent.Executors

private const val ANDROID_PORTAL_HOST = "app.zelpx.com"
private const val ANDROID_PORTAL_BASE = "https://$ANDROID_PORTAL_HOST"

class PortalActivity : ComponentActivity() {
    private inner class NativeSignInBridge {
        @JavascriptInterface
        fun registerPushSession(accessToken: String, role: String) {
            if (role !in setOf("customer", "contractor")) return
            registerZelpxFcmToken(this@PortalActivity, accessToken, role)
        }

        @JavascriptInterface
        fun startOAuth(provider: String, role: String) {
            if (provider !in setOf("google", "facebook") || role !in setOf("customer", "contractor")) return
            runOnUiThread { startNativeOAuth(provider, role) }
        }

        @JavascriptInterface
        fun onOAuthError() {
            runOnUiThread { oauthInProgress = false }
        }

        @JavascriptInterface
        fun onSessionInstalled(success: Boolean, message: String?) {
            runOnUiThread {
                val target = pendingAuthenticatedTarget
                if (success && target != null) {
                    pendingAuthenticatedTarget = null
                    val cleanedIntent = Intent(intent)
                    cleanedIntent.removeExtra("access_token")
                    cleanedIntent.removeExtra("refresh_token")
                    setIntent(cleanedIntent)
                    web?.loadUrl(target.toString())
                } else {
                    pendingAuthenticatedTarget = null
                    oauthInProgress = false
                    showOAuthMessage(message?.takeIf { it.isNotBlank() } ?: "Could not finish signing in. Please try again.")
                }
            }
        }

        // Compatibility with older cached portal HTML: never open a second login screen.
        @JavascriptInterface
        fun openNativeSignIn(role: String) {
            if (role !in setOf("customer", "contractor")) return
            showOAuthMessage("Please tap Google or Facebook again to continue.")
        }
    }

    private var web: WebView? = null
    private var progress: ProgressBar? = null

    private var oauthInProgress = false
    private var pendingOAuthCallback: Uri? = null
    private var pendingAuthenticatedTarget: Uri? = null

    private val authIo = Executors.newSingleThreadExecutor()
    private val authRepository by lazy { NativeAuthRepository(this) }

    private fun startNativeOAuth(provider: String, role: String) {
        if (oauthInProgress) return
        oauthInProgress = true
        showOAuthMessage("")
        try {
            val authorizationUrl = authRepository.createOAuthUrl(provider, role)
            CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(authorizationUrl))
        } catch (error: Exception) {
            failOAuth(error)
        }
    }

    private fun completeOAuthCallback(callback: Uri) {
        val error = callback.getQueryParameter("error_description") ?: callback.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            failOAuth(IllegalStateException(error))
            return
        }
        val code = callback.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            failOAuth(IllegalStateException("Google/Facebook did not return an authorization code."))
            return
        }
        oauthInProgress = true
        authIo.execute {
            try {
                val (session, role) = authRepository.exchangeOAuthCode(code)
                runOnUiThread {
                    oauthInProgress = false
                    val target = Uri.parse(ANDROID_PORTAL_BASE + if (role == "contractor") "/contractor" else "/customer")
                    pendingAuthenticatedTarget = target
                    val accessJson = org.json.JSONObject.quote(session.accessToken)
                    val refreshJson = org.json.JSONObject.quote(session.refreshToken)
                    val script = "(function(){var tries=0;function install(){var db=window.zelpxDb;if(db&&db.auth&&typeof db.auth.setSession==='function'){db.auth.setSession({access_token:$accessJson,refresh_token:$refreshJson}).then(function(r){if(r&&r.error){window.ZELPXNativeSignIn.onSessionInstalled(false,String(r.error.message||r.error));}else{window.ZELPXNativeSignIn.onSessionInstalled(true,'');}}).catch(function(e){window.ZELPXNativeSignIn.onSessionInstalled(false,String(e&&e.message||e));});}else if(++tries<80){setTimeout(install,250);}else{window.ZELPXNativeSignIn.onSessionInstalled(false,'ZELPX could not initialize its secure session. Please retry sign-in.');}}install();})();"
                    web?.evaluateJavascript(script, null)
                }
            } catch (failure: Exception) {
                failOAuth(failure)
            }
        }
    }

    private fun failOAuth(error: Throwable) {
        runOnUiThread {
            oauthInProgress = false
            showOAuthMessage(error.message ?: "Could not complete sign-in. Please try again.")
        }
    }

    private fun showOAuthMessage(message: String) {
        val safe = org.json.JSONObject.quote(message)
        web?.evaluateJavascript(
            "(function(){var e=document.getElementById('zelpxNativeAuthError');if(!e){e=document.createElement('div');e.id='zelpxNativeAuthError';e.style.cssText='margin:12px 0;padding:10px 12px;border-radius:8px;background:#fff0e9;color:#8b3218;font:14px Arial';(document.querySelector('form')||document.body).prepend(e);}e.textContent=$safe;})();",
            null
        )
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

    private fun oauthResumeUrl(callback: Uri): Uri {
        // Keep the OAuth authorization code inside the same WebView origin so
        // Supabase JS can read its PKCE verifier from WebView localStorage.
        val portal = callback.getQueryParameter("portal")
            ?: getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).getString("web_oauth_role", "contractor")
        val returnPath = if (portal == "customer") "/customer" else "/contractor"
        getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).edit().remove("web_oauth_role").apply()
        return Uri.Builder()
            .scheme("https")
            .authority(ANDROID_PORTAL_HOST)
            .path(returnPath)
            .encodedQuery(callback.encodedQuery)
            .encodedFragment(callback.encodedFragment)
            .build()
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
        runCatching { ZelpxFirebaseConfig.initialize(this) }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7302)
        }
        val path = intent.getStringExtra("path") ?: "/"
        val incomingUri = intent.data
        val requestedUri = if (incomingUri?.scheme == "com.zelpx.mobile" && incomingUri.host == "auth") {
            pendingOAuthCallback = incomingUri
            val role = getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).getString("oauth_pending_role", "customer")
            Uri.parse(ANDROID_PORTAL_BASE + if (role == "contractor") "/contractor" else "/customer")
        } else incomingUri ?: Uri.parse(ANDROID_PORTAL_BASE + path)
        val initialUrl = androidPortalUrl(requestedUri).toString()
        val root = FrameLayout(this)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        progress = bar
        root.addView(bar, FrameLayout.LayoutParams(-1, 4))
        val view = WebView(this)
        web = view
        // Android-only navigation: swipe right from a dashboard to Home;
        // swipe left from Home to the last-used customer/contractor dashboard.
        var swipeDownX = 0f
        var swipeDownY = 0f
        val swipeThreshold = 72f * resources.displayMetrics.density
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeDownX = event.x
                    swipeDownY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - swipeDownX
                    val dy = event.y - swipeDownY
                    if (kotlin.math.abs(dx) >= swipeThreshold &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        val current = runCatching { Uri.parse(web?.url).path.orEmpty() }.getOrDefault("")
                        val prefs = getSharedPreferences("zelpx_navigation", MODE_PRIVATE)
                        val lastPortal = prefs.getString("last_portal_path", "/customer") ?: "/customer"
                        if (dx > 0 && (current.startsWith("/customer") || current.startsWith("/contractor"))) {
                            web?.loadUrl(ANDROID_PORTAL_BASE + "/")
                        } else if (dx < 0 && (current.isBlank() || current == "/")) {
                            web?.loadUrl(ANDROID_PORTAL_BASE + lastPortal)
                        }
                    }
                }
            }
            false
        }
        view.addJavascriptInterface(NativeSignInBridge(), "ZELPXNativeSignIn")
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
                // Social sign-in must use native SDKs; do not open an OAuth browser.
                if (uri.scheme == "https" && uri.host?.equals("zsrnjkndgbchfxibxiyd.supabase.co", true) == true &&
                    uri.path?.startsWith("/auth/v1/authorize") == true) {
                    oauthInProgress = false
                    showOAuthMessage("Please use the Google or Facebook button on this page to sign in.")
                    return true
                }
                if (uri.scheme == "https" && isZelpxPortalHost(uri.host)) return false
                if (uri.scheme == "com.zelpx.mobile" && uri.host == "auth") {
                    completeOAuthCallback(uri)
                    return true
                }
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
                // Android-only premium navigation and dashboard styling. The web site is untouched.
                val premiumCss = """
                    :root{--zelpx-orange:#f36a2d;--zelpx-orange-dark:#d94d18;--zelpx-ink:#191a18;--zelpx-muted:#77766f;--zelpx-paper:#f7f5f0;--zelpx-line:#e9e5dc;--zelpx-card:#fff}
                    html{scroll-behavior:smooth}
                    body{background:var(--zelpx-paper)!important;color:var(--zelpx-ink)!important}
                    button,a,input,select,textarea{touch-action:manipulation}
                    button,.btn,.primary{transition:transform .16s ease,box-shadow .16s ease,background .16s ease}
                    button:active,.btn:active{transform:scale(.985)}
                    button:focus-visible,a:focus-visible,input:focus-visible,select:focus-visible,textarea:focus-visible{outline:3px solid #ffbd98!important;outline-offset:2px}
                    header,.top,.dashboard-topbar{background:#fff!important}
                    header{box-shadow:0 4px 22px #21170d0b!important}
                    .logo{font-weight:950!important;letter-spacing:-.06em!important}
                    .btn,button:not(.secondary):not(.secondary-button):not(.dashboard-menu-button):not(.dashboard-home-card):not(.tab){background:var(--zelpx-orange)!important;border-color:var(--zelpx-orange)!important;color:#fff!important;border-radius:14px!important;font-weight:800!important;box-shadow:0 5px 14px #ef6b2b24}
                    .btn.outline,.secondary,.secondary-button{background:#fff!important;color:var(--zelpx-ink)!important;border:1px solid var(--zelpx-line)!important;box-shadow:none!important}
                    .card,.lead,.profile-panel,.request-card,.dashboard-home-card,.stat{background:var(--zelpx-card)!important;border:1px solid var(--zelpx-line)!important;border-radius:20px!important;box-shadow:0 8px 28px #21170d08!important}
                    h1,h2,h3{letter-spacing:-.035em!important;color:var(--zelpx-ink)!important}
                    p,.muted,.subtitle{color:var(--zelpx-muted)}
                    input,select,textarea{border:1px solid #e4dfd5!important;border-radius:13px!important;background:#fff!important;min-height:46px!important;color:var(--zelpx-ink)!important}
                    label{font-weight:750!important;color:#45443f!important}
                    .hero{background:linear-gradient(135deg,#191a18 0%,#29251f 60%,#3a241b 100%)!important;color:#fff!important}
                    .hero h1,.hero h2,.hero p,.hero .eyebrow{color:#fff!important}
                    .hero .btn,.hero button{background:var(--zelpx-orange)!important}
                    .hero .searchbox,.hero .art-card{border-radius:22px!important;box-shadow:0 18px 50px #0003!important}
                    .block{padding-top:clamp(42px,7vw,76px)!important;padding-bottom:clamp(42px,7vw,76px)!important}
                    .section-head{gap:18px!important}
                    .section-head h2{line-height:1.04!important}
                    .two{gap:16px!important}
                    .two>.card,.two>article{border-radius:20px!important;padding:22px!important}
                    .top,.dashboard-intro,.dashboard-topbar{border-radius:0 0 20px 20px!important}
                    .dashboard-intro{background:linear-gradient(125deg,#191a18,#30251e)!important;color:white!important;padding:22px!important}
                    .dashboard-intro h1,.dashboard-intro p,.dashboard-intro .dashboard-eyebrow{color:white!important}
                    .dashboard-eyebrow{color:#ffb18b!important;font-weight:850!important;letter-spacing:.1em!important}
                    .statrow{display:grid!important;grid-template-columns:repeat(3,minmax(0,1fr))!important;gap:10px!important;margin:14px 0!important}
                    .stat{padding:14px!important;min-width:0!important}
                    .stat strong{font-size:clamp(20px,5vw,28px)!important;color:var(--zelpx-orange-dark)!important}
                    .tabs,.dashboard-menu{display:flex!important;gap:8px!important;overflow-x:auto!important;white-space:nowrap!important;padding:8px!important;margin:14px 0!important;background:#fff!important;border:1px solid var(--zelpx-line)!important;border-radius:16px!important;scrollbar-width:none!important;position:sticky!important;top:0!important;z-index:20!important}
                    .tabs::-webkit-scrollbar,.dashboard-menu::-webkit-scrollbar{display:none}
                    .tabs button,.dashboard-menu-button{flex:0 0 auto!important;min-height:44px!important;padding:10px 15px!important;border-radius:12px!important;background:#f5f2ec!important;color:#4a4943!important;border:1px solid transparent!important;box-shadow:none!important}
                    .tabs button.active,.dashboard-menu-button.active{background:#1c1d1a!important;color:#fff!important;border-color:#1c1d1a!important}
                    .dashboard-home-grid{display:grid!important;grid-template-columns:repeat(2,minmax(0,1fr))!important;gap:12px!important}
                    .dashboard-home-card{padding:18px!important;text-align:left!important;color:var(--zelpx-ink)!important;min-height:130px!important;display:flex!important;flex-direction:column!important;align-items:flex-start!important;gap:8px!important}
                    .dashboard-home-icon{background:#fff0e7!important;border-radius:14px!important;padding:10px!important;color:var(--zelpx-orange-dark)!important}
                    #availablePanel,#purchasesPanel,#companyPanel,#adminPanel{scroll-margin-top:76px}
                    .lead-controls{display:grid!important;grid-template-columns:1fr 1fr!important;gap:9px!important}
                    .lead-toolbar{display:flex!important;align-items:center!important;justify-content:space-between!important;gap:10px!important;flex-wrap:wrap!important}
                    .dashboard-topbar{padding:16px!important}
                    .dashboard-topbar h1{font-size:clamp(24px,6vw,32px)!important}
                    .dashboard-page h2{margin-top:8px!important}
                    .dashboard-menu-button{font-weight:800!important}
                    .dashboard-home-card strong{font-size:16px!important}
                    .dashboard-home-card span:last-child{font-size:13px!important;color:var(--zelpx-muted)!important;line-height:1.4!important}
                    #authView,.auth-card{border-radius:22px!important;box-shadow:0 12px 36px #21170d0c!important}
                    @media(max-width:600px){
                      body{font-size:15px!important}
                      main,.container{padding-left:14px!important;padding-right:14px!important}
                      .dashboard-intro{padding:18px!important}
                      .statrow{gap:7px!important}
                      .stat{padding:11px 9px!important}
                      .stat .muted{font-size:11px!important;line-height:1.25!important}
                      .stat strong{font-size:20px!important}
                      .lead-controls{grid-template-columns:1fr!important}
                      .dashboard-home-grid{grid-template-columns:1fr 1fr!important}
                      .dashboard-home-card{min-height:120px!important;padding:14px!important}
                      .tabs,.dashboard-menu{margin-left:-2px!important;margin-right:-2px!important}
                      .dashboard-intro h1{font-size:27px!important}
                      .hero-grid{gap:24px!important}
                      .searchgrid{grid-template-columns:1fr!important}
                      .searchgrid .btn{width:100%!important}
                    }
                    @media(prefers-reduced-motion:reduce){*,*::before,*::after{scroll-behavior:auto!important;transition:none!important;animation:none!important}}
                """.trimIndent()
                val premiumCssJson = org.json.JSONObject.quote(premiumCss)
                v?.evaluateJavascript("(function(){var s=document.getElementById('zelpxNativePremiumStyle');if(!s){s=document.createElement('style');s.id='zelpxNativePremiumStyle';document.head.appendChild(s);}s.textContent=$premiumCssJson;document.documentElement.classList.add('zelpx-native-premium');})();", null)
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
                // Android-only: hide the unfinished legal-draft warning on the Legal & Policies page.
                if (runCatching { Uri.parse(url).path?.trimEnd('/') in listOf("/legal", "/legal.html") }.getOrDefault(false)) {
                    v?.evaluateJavascript("(function(){document.querySelectorAll('.notice').forEach(function(el){if((el.innerText||el.textContent||'').includes('Policy drafts'))el.remove();});})();", null)
                }
                // Override the old website behavior that opened a second native login
                // form. Both social buttons now start the same Supabase PKCE flow.
                v?.evaluateJavascript("(function(){if(window.__zelpxNativeSocialBound)return;window.__zelpxNativeSocialBound=true;window.ZELPXNativeOAuthResult=function(m){if(!m){var e=document.getElementById('zelpxNativeAuthError');if(e)e.remove();window.__zelpxNativeAuthReloadPending=true;setTimeout(function(){if(window.__zelpxNativeAuthReloadPending){window.__zelpxNativeAuthReloadPending=false;window.location.reload();}},750);return;}if(window.ZELPXNativeSignIn)window.ZELPXNativeSignIn.onOAuthError();var e=document.getElementById('zelpxNativeAuthError');if(!e){e=document.createElement('div');e.id='zelpxNativeAuthError';e.style.cssText='margin:12px 0;padding:10px;border-radius:8px;background:#fff0e9;color:#8b3218;font:14px Arial';(document.querySelector('form')||document.body).prepend(e);}e.textContent=m;};document.addEventListener('click',function(e){var b=e.target&&e.target.closest('#contractorGoogleSignInButton,#contractorFacebookSignInButton,#googleSignInButton,#facebookSignInButton');if(!b)return;var id=b.id;var provider=id.toLowerCase().indexOf('facebook')>=0?'facebook':'google';var role=id.indexOf('contractor')===0?'contractor':'customer';if(window.ZELPXNativeSignIn&&window.ZELPXNativeSignIn.startOAuth){e.preventDefault();e.stopImmediatePropagation();window.ZELPXNativeSignIn.startOAuth(provider,role);}},true);})();", null)
                v?.evaluateJavascript("(function(){if(window.__zelpxFcmSessionBridge)return;window.__zelpxFcmSessionBridge=true;var tries=0;function bind(){var db=window.zelpxDb;if(!db||!db.auth){if(++tries<80)setTimeout(bind,250);return;}function send(session){if(!session||!session.access_token||!window.ZELPXNativeSignIn)return;var role=/customer/i.test(location.pathname)?'customer':'contractor';window.ZELPXNativeSignIn.registerPushSession(session.access_token,role);}db.auth.getSession().then(function(r){send(r&&r.data&&r.data.session);}).catch(function(){});db.auth.onAuthStateChange(function(event,session){if(session)send(session);});}bind();})();", null)
                // Reinforce mobile hamburger navigation inside Android WebView.
                v?.evaluateJavascript("(function(){var b=document.getElementById('burger'),m=document.getElementById('menu');if(!b||!m||b.dataset.zelpxNativeMenu==='1')return;b.dataset.zelpxNativeMenu='1';function show(open){m.hidden=!open;m.style.display=open?'grid':'none';m.style.zIndex='2000';m.style.position='absolute';m.style.top='100%';m.style.right='15px';m.style.left='15px';m.style.width='auto';b.setAttribute('aria-expanded',String(open));}b.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();show(m.hidden);},true);m.addEventListener('click',function(e){if(e.target&&e.target.closest('a'))show(false);},true);})();", null)
                val callback = pendingOAuthCallback
                if (callback != null) {
                    pendingOAuthCallback = null
                    completeOAuthCallback(callback)
                }
                val finishedUri = runCatching { Uri.parse(url) }.getOrNull()
                val host = finishedUri?.host?.lowercase()
                if (host == ANDROID_PORTAL_HOST) {
                    val finishedPath = finishedUri.path.orEmpty()
                    if (finishedPath.startsWith("/customer") || finishedPath.startsWith("/contractor")) {
                        getSharedPreferences("zelpx_navigation", MODE_PRIVATE).edit()
                            .putString("last_portal_path", finishedPath).apply()
                    }
                    val accessToken = intent.getStringExtra("access_token")
                    val refreshToken = intent.getStringExtra("refresh_token")
                    // Session installation is completed before navigation in onSessionInstalled().
                    // Do not race the contractor page against Supabase WebView persistence.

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
            completeOAuthCallback(callback)
        } else if (callback != null && callback.scheme == "https" &&
            callback.host in setOf("app.zelpx.com", ANDROID_PORTAL_HOST) &&
            (callback.path?.startsWith("/contractor") == true || callback.path?.startsWith("/customer") == true)) {
            web?.loadUrl(androidPortalUrl(callback).toString())
        } else {
            val path = newIntent.getStringExtra("path")
            if (!path.isNullOrBlank()) web?.loadUrl(ANDROID_PORTAL_BASE + path)
        }
    }

    override fun onBackPressed() {
        val current = web
        if (current?.canGoBack() == true) current.goBack() else super.onBackPressed()
    }

    override fun onDestroy() { web?.stopLoading(); web?.destroy(); web = null; authIo.shutdown(); super.onDestroy() }
}