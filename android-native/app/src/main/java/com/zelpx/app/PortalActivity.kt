package com.zelpx.app

import android.annotation.SuppressLint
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
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

private const val ANDROID_PORTAL_HOST = "app.zelpx.com"
private const val ANDROID_PORTAL_BASE = "https://$ANDROID_PORTAL_HOST"
private const val GOOGLE_WEB_CLIENT_ID = "1015177858550-pck7mfupdjkkmqm5ht3ag9p382ej4d5h.apps.googleusercontent.com"

class PortalActivity : ComponentActivity() {
    private inner class NativeSignInBridge {
        @JavascriptInterface
        fun openNativeSignIn(role: String) {
            if (role != "customer" && role != "contractor") return
            runOnUiThread {
                startActivity(Intent(this@PortalActivity, MainActivity::class.java)
                    .putExtra("native_auth_role", role)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }

        @JavascriptInterface
        fun signInWithGoogle(role: String) {
            if (role != "customer" && role != "contractor") return
            runOnUiThread { launchGoogleSignIn(role) }
        }
    }

    private var web: WebView? = null
    private var progress: ProgressBar? = null

    private var googleSignInInProgress = false

    private fun launchGoogleSignIn(role: String) {
        if (googleSignInInProgress) return
        googleSignInInProgress = true
        val option = GetSignInWithGoogleOption.Builder(serverClientId = GOOGLE_WEB_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        CredentialManager.create(this).getCredentialAsync(
            this, request, null, mainExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val token = try {
                        val credential = result.credential
                        if (credential is CustomCredential &&
                            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                        ) GoogleIdTokenCredential.createFrom(credential.data).idToken
                        else throw IllegalStateException("Google did not return a valid account token.")
                    } catch (error: Exception) {
                        googleSignInInProgress = false
                        showGoogleSignInError(error.message ?: "Google sign-in could not be completed.")
                        return
                    }
                    Thread {
                        val outcome = runCatching {
                            val auth = NativeAuthRepository(this@PortalActivity)
                            val session = auth.signInWithProviderToken("google", token)
                            if (role == "contractor") auth.syncContractorSignupMetadata()
                            if (auth.currentProfileRole() == "admin") {
                                auth.signOut()
                                throw IllegalStateException("Administrator accounts can only use the administrator website.")
                            }
                            session
                        }
                        runOnUiThread {
                            googleSignInInProgress = false
                            outcome.onSuccess { session ->
                                val access = org.json.JSONObject.quote(session.accessToken)
                                val refresh = org.json.JSONObject.quote(session.refreshToken)
                                web?.evaluateJavascript(
                                    "(function(){var s={access_token:$access,refresh_token:$refresh};" +
                                        "if(window.zelpxDb&&window.zelpxDb.auth){" +
                                        "window.zelpxDb.auth.setSession(s).then(function(){window.dispatchEvent(new Event('zelpx:native-authenticated'));})" +
                                        ".catch(function(e){console.error('ZELPX Google session handoff failed',e);});" +
                                        "}else{console.error('ZELPX auth client is not ready for Google session handoff');}" +
                                        "})();", null
                                )
                            }.onFailure { showGoogleSignInError(it.message ?: "Google sign-in failed. Please try again.") }
                        }
                    }.start()
                }
                override fun onError(error: GetCredentialException) {
                    googleSignInInProgress = false
                    showGoogleSignInError(error.message ?: "Google sign-in was cancelled or could not be completed.")
                }
            }
        )
    }

    private fun showGoogleSignInError(message: String) {
        val safe = org.json.JSONObject.quote(message)
        web?.evaluateJavascript(
            "(function(){var m=$safe;var e=document.getElementById('zelpxNativeAuthError');" +
                "if(!e){e=document.createElement('div');e.id='zelpxNativeAuthError';" +
                "e.style.cssText='margin:12px 0;padding:10px 12px;border-radius:8px;background:#fff0e9;color:#8b3218;font:14px Arial';" +
                "var form=document.querySelector('form')||document.body;form.prepend(e);}" +
                "e.textContent=m;})();", null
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
        val returnPath = if (portal == "customer") "/" else "/contractor"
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
        val path = intent.getStringExtra("path") ?: "/"
        val incomingUri = intent.data
        val requestedUri = if (incomingUri?.scheme == "com.zelpx.mobile" && incomingUri.host == "auth") {
            oauthResumeUrl(incomingUri)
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
                // Keep Supabase OAuth out of Chrome. Google is completed natively
                // and its session is injected into this same WebView login page.
                val isSupabaseOAuth = uri.scheme == "https" &&
                    uri.host?.equals("zsrnjkndgbchfxibxiyd.supabase.co", ignoreCase = true) == true &&
                    uri.path?.startsWith("/auth/v1/authorize") == true
                if (isSupabaseOAuth) {
                    val provider = uri.getQueryParameter("provider")?.lowercase()
                    val currentPath = runCatching { Uri.parse(v.url).path.orEmpty() }.getOrDefault("")
                    val role = if (currentPath.startsWith("/contractor")) "contractor" else "customer"
                    if (provider == "google") {
                        launchGoogleSignIn(role)
                        return true
                    }
                    if (provider == "facebook") {
                        // Keep Facebook OAuth in the existing WebView session; never open
                        // the second native Compose login screen.
                        getSharedPreferences("zelpx_native_auth", MODE_PRIVATE)
                            .edit().putString("web_oauth_role", role).apply()
                        return false
                    }
                    return true
                }
                if (uri.scheme == "https" && isZelpxPortalHost(uri.host)) return false
                if (uri.scheme == "com.zelpx.mobile" && uri.host == "auth") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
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
                // Keep the existing website login page visible. Google opens one
                // native account chooser, then returns its session to this same page.
                v?.evaluateJavascript("(function(){if(window.__zelpxNativeSocialBound)return;window.__zelpxNativeSocialBound=true;document.addEventListener('click',function(e){var b=e.target&&e.target.closest('#contractorGoogleSignInButton,#googleSignInButton');if(!b)return;var role=(b.id.indexOf('contractor')===0)?'contractor':'customer';if(window.ZELPXNativeSignIn&&window.ZELPXNativeSignIn.signInWithGoogle){e.preventDefault();e.stopImmediatePropagation();window.ZELPXNativeSignIn.signInWithGoogle(role);}},true);})();", null)
                // Reinforce mobile hamburger navigation inside Android WebView.
                v?.evaluateJavascript("(function(){var b=document.getElementById('burger'),m=document.getElementById('menu');if(!b||!m||b.dataset.zelpxNativeMenu==='1')return;b.dataset.zelpxNativeMenu='1';function show(open){m.hidden=!open;m.style.display=open?'grid':'none';m.style.zIndex='2000';m.style.position='absolute';m.style.top='100%';m.style.right='15px';m.style.left='15px';m.style.width='auto';b.setAttribute('aria-expanded',String(open));}b.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();show(m.hidden);},true);m.addEventListener('click',function(e){if(e.target&&e.target.closest('a'))show(false);},true);})();", null)
                val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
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
            web?.loadUrl(oauthResumeUrl(callback).toString())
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