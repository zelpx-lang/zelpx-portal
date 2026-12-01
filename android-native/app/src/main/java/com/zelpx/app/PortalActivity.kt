package com.zelpx.app

import android.annotation.SuppressLint
import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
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
        fun openAppSettings() {
            runOnUiThread { showAppSettings() }
        }

        @JavascriptInterface
        fun registerPushSession(accessToken: String, role: String) {
            if (role !in setOf("customer", "contractor")) return
            registerZelpxFcmToken(this@PortalActivity, accessToken, role)
        }

        @JavascriptInterface
        fun isSoundEnabled(): Boolean {
            return getSharedPreferences("zelpx_app_settings", MODE_PRIVATE).getBoolean("sound_alerts", true)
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

    private fun showAppSettings() {
        val prefs = getSharedPreferences("zelpx_app_settings", MODE_PRIVATE)
        val options = arrayOf("Sound alerts", "Background notifications")
        val checked = booleanArrayOf(
            prefs.getBoolean("sound_alerts", true),
            prefs.getBoolean("background_notifications", true)
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle("ZELPX Settings")
            .setMultiChoiceItems(options, checked) { _, which, enabled ->
                if (which == 0) {
                    prefs.edit().putBoolean("sound_alerts", enabled).apply()
                } else {
                    prefs.edit().putBoolean("background_notifications", enabled).apply()
                    if (enabled && Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7301)
                    }
                }
            }
            .setNeutralButton("Test sound") { _, _ ->
                runCatching {
                    val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250)
                    tone.release()
                }
            }
            .setPositiveButton("Done", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(android.graphics.Color.rgb(201, 91, 43))
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(android.graphics.Color.rgb(201, 91, 43))
        }
        dialog.show()
    }

    private fun bindNativeSettingsButton(view: WebView) {
        val script = """
            (function(){
              if(window.__zelpxNativeSettingsBound)return;
              window.__zelpxNativeSettingsBound=true;
              document.addEventListener('click',function(event){
                var button=event.target&&event.target.closest('#settingsBtn,[data-native-settings]');
                if(!button)return;
                if(window.ZELPXAppSettings&&window.ZELPXAppSettings.openAppSettings){
                  event.preventDefault();event.stopImmediatePropagation();
                  window.ZELPXAppSettings.openAppSettings();
                }
              },true);
              var oldSound=window.playIncomingChatSound;
              if(typeof oldSound==='function'&&!oldSound.__zelpxWrapped){
                var wrapped=function(){
                  try{if(window.ZELPXAppSettings&&!window.ZELPXAppSettings.isSoundEnabled())return;}catch(e){}
                  return oldSound.apply(this,arguments);
                };
                wrapped.__zelpxWrapped=true;window.playIncomingChatSound=wrapped;
              }
            })();
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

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
                // Android-only: hide the unfinished legal-draft warning on the Legal & Policies page.
                if (runCatching { Uri.parse(url).path?.trimEnd('/') in listOf("/legal", "/legal.html") }.getOrDefault(false)) {
                    v?.evaluateJavascript("(function(){document.querySelectorAll('.notice').forEach(function(el){if((el.innerText||el.textContent||'').includes('Policy drafts'))el.remove();});})();", null)
                }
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
                // Override the old website behavior that opened a second native login
                // form. Both social buttons now start the same Supabase PKCE flow.
                v?.evaluateJavascript("(function(){if(window.__zelpxNativeSocialBound)return;window.__zelpxNativeSocialBound=true;window.ZELPXNativeOAuthResult=function(m){if(!m){var e=document.getElementById('zelpxNativeAuthError');if(e)e.remove();window.__zelpxNativeAuthReloadPending=true;setTimeout(function(){if(window.__zelpxNativeAuthReloadPending){window.__zelpxNativeAuthReloadPending=false;window.location.reload();}},750);return;}if(window.ZELPXNativeSignIn)window.ZELPXNativeSignIn.onOAuthError();var e=document.getElementById('zelpxNativeAuthError');if(!e){e=document.createElement('div');e.id='zelpxNativeAuthError';e.style.cssText='margin:12px 0;padding:10px;border-radius:8px;background:#fff0e9;color:#8b3218;font:14px Arial';(document.querySelector('form')||document.body).prepend(e);}e.textContent=m;};document.addEventListener('click',function(e){var b=e.target&&e.target.closest('#contractorGoogleSignInButton,#contractorFacebookSignInButton,#googleSignInButton,#facebookSignInButton');if(!b)return;var id=b.id;var provider=id.toLowerCase().indexOf('facebook')>=0?'facebook':'google';var role=id.indexOf('contractor')===0?'contractor':'customer';if(window.ZELPXNativeSignIn&&window.ZELPXNativeSignIn.startOAuth){e.preventDefault();e.stopImmediatePropagation();window.ZELPXNativeSignIn.startOAuth(provider,role);}},true);})();", null)
                v?.evaluateJavascript("(function(){if(window.__zelpxFcmSessionBridge)return;window.__zelpxFcmSessionBridge=true;var tries=0;function bind(){var db=window.zelpxDb;if(!db||!db.auth){if(++tries<80)setTimeout(bind,250);return;}function send(session){if(!session||!session.access_token||!window.ZELPXNativeSignIn)return;var role=/customer/i.test(location.pathname)?'customer':'contractor';window.ZELPXNativeSignIn.registerPushSession(session.access_token,role);}db.auth.getSession().then(function(r){send(r&&r.data&&r.data.session);}).catch(function(){});db.auth.onAuthStateChange(function(event,session){if(session)send(session);});}bind();})();", null)
                v?.evaluateJavascript("(function(){window.ZELPXAppSettings={openAppSettings:function(){if(window.ZELPXNativeSignIn)window.ZELPXNativeSignIn.openAppSettings();},isSoundEnabled:function(){return !window.ZELPXNativeSignIn||window.ZELPXNativeSignIn.isSoundEnabled();}};})();", null)
                v?.let { bindNativeSettingsButton(it) }
                // Android home: horizontal swipe advances between main page sections.
                if (runCatching { Uri.parse(url).path in listOf("/", "/index.html") }.getOrDefault(false)) {
                    v?.evaluateJavascript("""
                        (function(){
                          if(window.__zelpxNativeHomeSwipeBound)return;
                          window.__zelpxNativeHomeSwipeBound=true;
                          var ids=['services','how','why','who','faq'];
                          var sx=0,sy=0;
                          function current(){
                            var best=0,dist=Infinity;
                            var marker=window.innerHeight*.35;
                            ids.forEach(function(id,i){
                              var el=document.getElementById(id);if(!el)return;
                              var d=Math.abs(el.getBoundingClientRect().top-marker);
                              if(d<dist){dist=d;best=i;}
                            });
                            return best;
                          }
                          document.addEventListener('touchstart',function(e){
                            if(!e.touches||e.touches.length!==1)return;
                            var t=e.target;
                            if(t&&t.closest&&t.closest('input,textarea,select,button,a,[contenteditable="true"],.service-grid,.service-cards')){sx=0;return;}
                            sx=e.touches[0].clientX;sy=e.touches[0].clientY;
                          },{passive:true,capture:true});
                          document.addEventListener('touchend',function(e){
                            if(!sx||!e.changedTouches||!e.changedTouches.length)return;
                            var dx=e.changedTouches[0].clientX-sx;
                            var dy=e.changedTouches[0].clientY-sy;sx=0;
                            if(Math.abs(dx)<75||Math.abs(dx)<Math.abs(dy)*1.3)return;
                            var next=current()+(dx<0?1:-1);
                            if(next<0||next>=ids.length)return;
                            var target=document.getElementById(ids[next]);
                            if(target)target.scrollIntoView({behavior:'smooth',block:'start'});
                          },{passive:true,capture:true});
                        })();
                    """.trimIndent(), null)
                }
                // Native Android only: allow horizontal swipes between the contractor's
                // three bottom sections without interfering with vertical page scrolling.
                if (runCatching { Uri.parse(url).path?.startsWith("/contractor") == true }.getOrDefault(false)) {
                    v?.evaluateJavascript("""
                        (function(){
                          if(window.__zelpxNativeTabSwipeBound)return;
                          window.__zelpxNativeTabSwipeBound=true;
                          var startX=0,startY=0;
                          var tabs=['availablePanel','purchasesPanel','companyPanel'];
                          function activeIndex(){
                            for(var i=0;i<tabs.length;i++){
                              var panel=document.getElementById(tabs[i]);
                              if(panel&&!panel.classList.contains('hidden'))return i;
                            }
                            return 0;
                          }
                          document.addEventListener('touchstart',function(e){
                            if(!e.touches||e.touches.length!==1)return;
                            var t=e.target;
                            if(t&&t.closest&&t.closest('input,textarea,select,button,a,[contenteditable="true"],.chat-messages')){startX=0;return;}
                            startX=e.touches[0].clientX;startY=e.touches[0].clientY;
                          },{passive:true,capture:true});
                          document.addEventListener('touchend',function(e){
                            if(!startX||!e.changedTouches||!e.changedTouches.length)return;
                            var dx=e.changedTouches[0].clientX-startX;
                            var dy=e.changedTouches[0].clientY-startY;
                            startX=0;
                            if(Math.abs(dx)<75||Math.abs(dx)<Math.abs(dy)*1.35)return;
                            var next=activeIndex()+(dx<0?1:-1);
                            if(next<0||next>=tabs.length)return;
                            var tab=document.querySelector('.tabs button[data-tab="'+tabs[next]+'"]');
                            if(tab&&!tab.disabled)tab.click();
                          },{passive:true,capture:true});
                        })();
                    """.trimIndent(), null)
                }
                // Reinforce mobile hamburger navigation inside Android WebView.
                v?.evaluateJavascript("(function(){var b=document.getElementById('burger'),m=document.getElementById('menu');if(!b||!m||b.dataset.zelpxNativeMenu==='1')return;b.dataset.zelpxNativeMenu='1';function show(open){m.hidden=!open;m.style.display=open?'grid':'none';m.style.zIndex='2000';m.style.position='absolute';m.style.top='100%';m.style.right='15px';m.style.left='15px';m.style.width='auto';b.setAttribute('aria-expanded',String(open));}b.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();show(m.hidden);},true);m.addEventListener('click',function(e){if(e.target&&e.target.closest('a'))show(false);},true);})();", null)
                val callback = pendingOAuthCallback
                if (callback != null) {
                    pendingOAuthCallback = null
                    completeOAuthCallback(callback)
                }
                val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
                if (host == ANDROID_PORTAL_HOST) {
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