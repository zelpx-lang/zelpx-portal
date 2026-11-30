package com.zelpx.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.Executors

private val Paper = Color(0xFFF5F2EC)
private val Ink = Color(0xFF171816)
private val Orange = Color(0xFFF36B38)
private val Muted = Color(0xFF77746D)
private val Line = Color(0xFFE7E1D8)
private val White = Color.White

private const val GOOGLE_WEB_CLIENT_ID = "1015177858550-pck7mfupdjkkmqm5ht3ag9p382ej4d5h.apps.googleusercontent.com"

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var auth: NativeAuthRepository
    private var oauthCallbackHandler: ((android.net.Uri) -> Unit)? = null
    private var pendingOAuthCallback: android.net.Uri? = null
    private var paymentReturnHandler: ((Boolean) -> Unit)? = null
    private var pendingPaymentReturn: Boolean? = null

    private fun dispatchPaymentReturn(paid: Boolean) {
        val handler = paymentReturnHandler
        if (handler != null) handler(paid) else pendingPaymentReturn = paid
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = NativeAuthRepository(this)
        pendingOAuthCallback = intent.data?.takeIf { it.scheme == "com.zelpx.mobile" && it.host == "auth" }
        // The Android app opens the exact website homepage in WebView.
        // Native Compose screens are not used as substitutes for the browser UI.
        if (savedInstanceState == null && intent.data == null && intent.getStringExtra("native_auth_role") == null) {
            startActivity(Intent(this, PortalActivity::class.java).putExtra("path", "/"))
            finish()
            return
        }
        window.statusBarColor = AndroidColor.rgb(91,40,25)
        window.navigationBarColor = AndroidColor.rgb(245,242,236)
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Orange, background = Paper, surface = White, onSurface = Ink)) {
                var selectedRole by remember { mutableStateOf(intent.getStringExtra("native_auth_role")?.takeIf { it == "customer" || it == "contractor" }) }
                var screen by remember { mutableStateOf(if (selectedRole != null) "login" else "home") }
                var busy by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                var success by remember { mutableStateOf(false) }
                var email by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                var fullName by remember { mutableStateOf("") }
                var phone by remember { mutableStateOf("") }
                var loggedInRole by remember { mutableStateOf<String?>(null) }
                BackHandler(enabled = loggedInRole != null) { /* Prevent Android back-edge gestures from closing the dashboard. */ }
                oauthCallbackHandler = { callbackUri ->
                    val oauthError = callbackUri.getQueryParameter("error_description") ?: callbackUri.getQueryParameter("error")
                    val code = callbackUri.getQueryParameter("code")
                    if (!oauthError.isNullOrBlank()) {
                        busy = false
                        message = oauthError
                        success = false
                    } else if (!code.isNullOrBlank()) {
                        busy = true
                        message = "Finishing secure Facebook sign-in…"
                        io.execute {
                            val outcome = runCatching {
                                val (_, expectedRole) = auth.exchangeFacebookOAuthCode(code)
                                if (expectedRole == "contractor") auth.syncContractorSignupMetadata()
                                val actualRole = auth.currentProfileRole()
                                if (actualRole == "admin") {
                                    auth.signOut()
                                    throw IllegalStateException("Administrator accounts can only use the administrator website.")
                                }
                                expectedRole
                            }
                            runOnUiThread {
                                busy = false
                                outcome.onSuccess {
                                    loggedInRole = it
                                    selectedRole = it
                                    getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).edit().putString("active_role", it).apply()
                                    message = "Welcome to ZELPX."
                                    success = true
                                }.onFailure {
                                    message = it.message ?: "Facebook sign-in failed. Please try again."
                                    success = false
                                }
                            }
                        }
                    }
                }
                pendingOAuthCallback?.let { callback ->
                    pendingOAuthCallback = null
                    oauthCallbackHandler?.invoke(callback)
                }

                LaunchedEffect(Unit) {
                    io.execute {
                        val restoredProfileRole = runCatching { auth.currentProfileRole() }.getOrNull()
                        val savedActiveRole = getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).getString("active_role", null)
                        val restoredRole = savedActiveRole?.takeIf { it == "customer" || it == "contractor" }
                            ?: restoredProfileRole?.takeIf { it == "customer" || it == "contractor" }
                        runOnUiThread {
                            if (restoredRole != null) {
                                loggedInRole = restoredRole
                                selectedRole = restoredRole
                            }
                        }
                    }
                }

                LaunchedEffect(loggedInRole) {
                    if (loggedInRole == "contractor") {
                        val accessToken = auth.currentAccessToken()
                        val refreshToken = auth.currentRefreshToken()
                        if (!accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()) {
                            startActivity(Intent(this@MainActivity, PortalActivity::class.java)
                                .putExtra("path", "/contractor")
                                .putExtra("access_token", accessToken)
                                .putExtra("refresh_token", refreshToken))
                            finish()
                        } else {
                            loggedInRole = null
                            message = "Your session is missing. Please sign in again."
                            success = false
                        }
                    }
                }

                fun runTask(action: () -> String) {
                    busy = true; message = ""; success = false
                    io.execute {
                        val result = runCatching(action)
                        runOnUiThread {
                            busy = false
                            result.onSuccess { message = it; success = true }
                                .onFailure { message = it.message ?: "Something went wrong. Please try again."; success = false }
                        }
                    }
                }

                when {
                    loggedInRole != null -> NativeDashboard(
                        role = loggedInRole!!,
                        email = auth.currentEmail().orEmpty(),
                        auth = auth,
                        hostActivity = this@MainActivity,
                        setPaymentReturnHandler = { handler ->
                            paymentReturnHandler = handler
                            pendingPaymentReturn?.let { paid -> pendingPaymentReturn = null; handler?.invoke(paid) }
                        },
                        io = io,
                        postToUi = { action -> runOnUiThread { action() } },
                        onSignOut = {
                            runTask { auth.signOut(); loggedInRole = null; selectedRole = null; screen = "home"; "Signed out." }
                        }
                    )
                    screen == "home" -> ZELPXHome(
                        onCustomer = { selectedRole = "customer"; screen = "login"; message = "" },
                        onContractor = { selectedRole = "contractor"; screen = "login"; message = "" },
                        onBrowse = { selectedRole = "customer"; screen = "login"; message = "Sign in as a customer to continue to ZELPX services." }
                    )
                    screen == "register" && selectedRole == "contractor" -> NativeContractorRegistration(
                        email = email, password = password, auth = auth, io = io,
                        postToUi = { action -> runOnUiThread { action() } },
                        busy = busy, message = message, success = success,
                        onEmail = { email = it }, onPassword = { password = it },
                        onBack = { screen = "login"; message = "" },
                        onSubmit = { metadata ->
                            runTask {
                                auth.signUpContractor(email, password, metadata)
                                if (auth.currentAccessToken() != null) auth.syncContractorSignupMetadata()
                                "Contractor application submitted. Check your email to confirm the account."
                            }
                        }
                    )
                    else -> NativeAuthScreen(
                        role = selectedRole ?: "customer", screen = screen,
                        email = email, onEmail = { email = it }, password = password, onPassword = { password = it },
                        fullName = fullName, onFullName = { fullName = it }, phone = phone, onPhone = { phone = it },
                        busy = busy, message = message, success = success,
                        onBack = { screen = "home"; message = "" },
                        onForgot = { screen = "forgot"; message = "" },
                        onRegister = { screen = "register"; message = "" },
                        onLogin = {
                            val role = selectedRole ?: "customer"
                            runTask {
                                auth.signInWithPassword(email, password)
                                if (role == "contractor") auth.syncContractorSignupMetadata()
                                val actualRole = auth.currentProfileRole()
                                if (actualRole == "admin") {
                                    auth.signOut()
                                    throw IllegalStateException("Administrator accounts can only use the administrator website.")
                                }
                                getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).edit().putString("active_role", role).apply()
                                runOnUiThread { loggedInRole = role }
                                "Welcome to ZELPX."
                            }
                        },
                        onCreateCustomer = {
                            runTask {
                                auth.signUpCustomer(email, password, fullName, phone)
                                "Registration submitted. Check your email to confirm your account, then sign in."
                            }
                        },
                        onReset = { runTask { auth.sendPasswordReset(email); "Password reset email sent. Check your inbox and spam folder." } },
                        onSocialSignIn = { provider ->
                            if (provider == "Google") {
                                busy = true
                                message = "Connecting securely to Google…"
                                success = false
                                startGoogleSignIn { tokenResult ->
                                    tokenResult.fold(
                                        onSuccess = { idToken ->
                                            io.execute {
                                                val outcome = runCatching {
                                                    auth.signInWithProviderToken("google", idToken)
                                                    if ((selectedRole ?: "customer") == "contractor") auth.syncContractorSignupMetadata()
                                                    val actualRole = auth.currentProfileRole()
                                                    if (actualRole == "admin") {
                                                        auth.signOut()
                                                        throw IllegalStateException("Administrator accounts can only use the administrator website.")
                                                    }
                                                    selectedRole ?: "customer"
                                                }
                                                runOnUiThread {
                                                    busy = false
                                                    outcome.onSuccess {
                                                        loggedInRole = it
                                                        getSharedPreferences("zelpx_native_auth", MODE_PRIVATE).edit().putString("active_role", it).apply()
                                                        message = "Welcome to ZELPX."
                                                        success = true
                                                    }.onFailure {
                                                        message = it.message ?: "Google sign-in failed. Please try again."
                                                        success = false
                                                    }
                                                }
                                            }
                                        },
                                        onFailure = {
                                            busy = false
                                            message = it.message ?: "Google sign-in was cancelled or could not be completed."
                                            success = false
                                        }
                                    )
                                }
                            } else {
                                busy = true
                                message = "Connecting securely to Facebook…"
                                success = false
                                try {
                                    val oauthUrl = auth.createFacebookOAuthUrl(selectedRole ?: "customer")
                                    androidx.browser.customtabs.CustomTabsIntent.Builder()
                                        .setShowTitle(true)
                                        .build()
                                        .launchUrl(this@MainActivity, android.net.Uri.parse(oauthUrl))
                                    message = "Complete Facebook sign-in in the secure ZELPX sign-in window. You will return to the app automatically."
                                } catch (error: Exception) {
                                    busy = false
                                    message = error.message ?: "Could not start Facebook sign-in."
                                    success = false
                                }
                            }
                        },
                        onSwitchRole = { selectedRole = if (selectedRole == "customer") "contractor" else "customer"; screen = "login"; message = "" }
                    )
                }
            }
        }
    }

    override fun onNewIntent(newIntent: android.content.Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        newIntent.data?.let { uri ->
            if (uri.scheme == "com.zelpx.mobile" && uri.host == "auth") {
                val handler = oauthCallbackHandler
                if (handler != null) handler(uri) else pendingOAuthCallback = uri
            } else if (uri.scheme == "com.zelpx.mobile" && uri.host == "payment") dispatchPaymentReturn(uri.path == "/success")
        }
    }

    private fun startGoogleSignIn(onToken: (Result<String>) -> Unit) {
        val credentialManager = CredentialManager.create(this)

        fun handleResponse(result: GetCredentialResponse) {
            try {
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    onToken(Result.success(googleCredential.idToken))
                } else {
                    onToken(Result.failure(IllegalStateException("Google did not return a supported ID token.")))
                }
            } catch (error: Exception) {
                onToken(Result.failure(error))
            }
        }

        fun launchButtonFallback() {
            val buttonOption = GetSignInWithGoogleOption.Builder(
                serverClientId = GOOGLE_WEB_CLIENT_ID
            ).build()
            val buttonRequest = GetCredentialRequest.Builder()
                .addCredentialOption(buttonOption)
                .build()
            credentialManager.getCredentialAsync(
                this,
                buttonRequest,
                null,
                mainExecutor,
                object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                    override fun onResult(result: GetCredentialResponse) = handleResponse(result)
                    override fun onError(error: GetCredentialException) {
                        onToken(Result.failure(error))
                    }
                }
            )
        }

        val googleOption = GetGoogleIdOption.Builder()
            .setServerClientId(GOOGLE_WEB_CLIENT_ID)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()
        credentialManager.getCredentialAsync(
            this,
            request,
            null,
            mainExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) = handleResponse(result)
                override fun onError(error: GetCredentialException) {
                    if (error is NoCredentialException) {
                        launchButtonFallback()
                    } else {
                        onToken(Result.failure(error))
                    }
                }
            }
        )
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }
}

@Composable
private fun NativeAuthScreen(
    role: String, screen: String,
    email: String, onEmail: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    fullName: String, onFullName: (String) -> Unit, phone: String, onPhone: (String) -> Unit,
    busy: Boolean, message: String, success: Boolean,
    onBack: () -> Unit, onForgot: () -> Unit, onRegister: () -> Unit,
    onLogin: () -> Unit, onCreateCustomer: () -> Unit, onReset: () -> Unit,
    onSocialSignIn: (String) -> Unit, onSwitchRole: () -> Unit
) {
    val customer = role == "customer"
    Column(Modifier.fillMaxSize().background(Paper).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink) }
            Text("ZELPX", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        }
        Spacer(Modifier.height(28.dp))
        Text(if (customer) "CUSTOMER ACCOUNT" else "CONTRACTOR ACCOUNT", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
        Text(when (screen) { "forgot" -> "Reset your password"; "register" -> "Create your account"; else -> "Welcome back" }, color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text(when (screen) {
            "forgot" -> "We’ll send a secure password reset link to your email."
            "register" -> if (customer) "Create a ZELPX customer account." else "Contractor registration will be added as a complete native flow."
            else -> if (customer) "Sign in to manage your home projects." else "Sign in to access your contractor account."
        }, color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
        Surface(color = White, shape = RoundedCornerShape(24.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                if (screen == "register" && customer) {
                    NativeField("Full name", fullName, onFullName)
                    NativeField("Phone number", phone, onPhone)
                }
                NativeField("Email address", email, onEmail)
                if (screen != "forgot") NativeField("Password", password, onPassword, true)
                if (screen == "login") TextButton(onClick = onForgot, modifier = Modifier.align(Alignment.End)) { Text("Forgot password?", color = Orange) }
                if (screen == "register" && !customer) Text("The full contractor application requires business details, work location, license status, and selected services. This registration is not enabled until those native fields and checks are connected.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 12.dp))
                Button(
                    onClick = when (screen) { "forgot" -> onReset; "register" -> if (customer) onCreateCustomer else ({ }); else -> onLogin },
                    enabled = !busy && (screen != "register" || customer),
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(50.dp), shape = RoundedCornerShape(14.dp)
                ) {
                    Text(if (busy) "Please wait…" else when (screen) { "forgot" -> "Send reset link"; "register" -> "Create account"; else -> "Sign in" }, fontWeight = FontWeight.Bold)
                    if (!busy) { Spacer(Modifier.width(8.dp)); Icon(Icons.Outlined.ArrowForward, null, modifier = Modifier.size(17.dp)) }
                }
                if (screen == "login") {
                    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        HorizontalDivider(Modifier.weight(1f), color = Line)
                        Text("  OR CONTINUE WITH  ", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        HorizontalDivider(Modifier.weight(1f), color = Line)
                    }
                    OutlinedButton(
                        onClick = { onSocialSignIn("Google") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp),
                        shape = RoundedCornerShape(13.dp)
                    ) { Text("G   Continue with Google", color = Ink, fontWeight = FontWeight.SemiBold) }
                    OutlinedButton(
                        onClick = { onSocialSignIn("Facebook") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp),
                        shape = RoundedCornerShape(13.dp)
                    ) { Text("f   Continue with Facebook", color = Ink, fontWeight = FontWeight.SemiBold) }
                }
                if (message.isNotBlank()) Text(message, color = if (success) Color(0xFF16734B) else Color(0xFFB42318), fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 14.dp))
            }
        }
        if (screen == "login") TextButton(onClick = onRegister, modifier = Modifier.padding(top = 10.dp)) { Text("Create an account", color = Orange, fontWeight = FontWeight.Bold) }
        if (screen == "register" || screen == "forgot") TextButton(onClick = onBack) { Text("Back to home", color = Muted) }
        TextButton(onClick = onSwitchRole, modifier = Modifier.padding(top = 4.dp)) { Text(if (customer) "I’m a contractor" else "I’m a customer", color = Muted) }
    }
}

@Composable
private fun NativeField(label: String, value: String, onValue: (String) -> Unit, password: Boolean = false) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(label.uppercase(), color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
        OutlinedTextField(value, onValue, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, shape = RoundedCornerShape(13.dp),
            visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
    }
}

@Composable
private fun NativeDashboard(
    role: String,
    email: String,
    auth: NativeAuthRepository,
    hostActivity: ComponentActivity,
    setPaymentReturnHandler: (((Boolean) -> Unit)?) -> Unit,
    io: java.util.concurrent.ExecutorService,
    postToUi: ((() -> Unit) -> Unit),
    onSignOut: () -> Unit
) {
    var tab by remember { mutableStateOf(if (role == "customer") "requests" else "leads") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var requests by remember { mutableStateOf(org.json.JSONArray()) }
    var leads by remember { mutableStateOf(org.json.JSONArray()) }
    var purchases by remember { mutableStateOf(org.json.JSONArray()) }
    var conversations by remember { mutableStateOf(org.json.JSONArray()) }
    var selectedConversationId by remember { mutableStateOf("") }
    var messageDraft by remember { mutableStateOf("") }
    var walletCents by remember { mutableStateOf(0L) }
    var purchaseAllowed by remember { mutableStateOf(false) }
    var purchaseReason by remember { mutableStateOf("Checking contractor verification…") }
    var selectedServiceNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var licenseEligibleNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var leadSearch by remember { mutableStateOf("") }
    var leadStatusFilter by remember { mutableStateOf("available") }
    var leadCategoryFilter by remember { mutableStateOf("") }
    var purchaseContacts by remember { mutableStateOf<Map<String, org.json.JSONObject>>(emptyMap()) }
    var contactLoadingId by remember { mutableStateOf("") }
    var selectedLeadToBuy by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var creditAmount by remember { mutableStateOf("25.00") }
    var checkoutBusy by remember { mutableStateOf(false) }
    val dashboardContext = androidx.compose.ui.platform.LocalContext.current

    fun refresh() {
        loading = true
        error = ""
        io.execute {
            val result = runCatching {
                if (role == "customer") {
                    val chats = auth.loadNativeConversations(role)
                    postToUi { conversations = chats }
                    auth.loadCustomerRequests()
                } else {
                    val loadedLeads = auth.loadContractorLeads()
                    val loadedPurchases = auth.loadContractorPurchases()
                    val balance = auth.currentWalletBalanceCents()
                    val chats = auth.loadNativeConversations(role)
                    val eligibility = auth.contractorPurchaseEligibility()
                    val allowed = eligibility.optBoolean("allowed", false)
                    val reason = eligibility.optString("reason").ifBlank { "Administrator verification is required before purchasing leads." }
                    val leadAccess = auth.contractorLeadCategoryAccess()
                    postToUi {
                        selectedServiceNames = leadAccess.selectedCategoryNames
                        licenseEligibleNames = leadAccess.eligibleCategoryNames
                        leads = loadedLeads
                        purchases = loadedPurchases
                        conversations = chats
                        walletCents = balance
                        purchaseAllowed = allowed
                        purchaseReason = reason
                    }
                    org.json.JSONArray()
                }
            }
            postToUi {
                loading = false
                result.onSuccess {
                    if (role == "customer") requests = it
                    error = ""
                }.onFailure { error = it.message ?: "Unable to load your ZELPX account." }
            }
        }
    }

    setPaymentReturnHandler { paid ->
        if (paid) {
            notice = "Payment successful. Updating your wallet balance…"
            refresh()
            io.execute {
                Thread.sleep(1800)
                postToUi { refresh() }
            }
        } else {
            notice = "Payment canceled. No credits were added."
        }
    }
    LaunchedEffect(role) { refresh() }
    LaunchedEffect(tab, role) {
        if (tab == "messages" || tab == "purchases") {
            while (true) {
                kotlinx.coroutines.delay(12000)
                io.execute {
                    val latest = runCatching {
                        if (selectedConversationId.isNotBlank()) auth.markNativeConversationRead(role, selectedConversationId)
                        auth.loadNativeConversations(role)
                    }
                    postToUi {
                        latest.onSuccess { fresh ->
                            val oldIds = (0 until conversations.length()).flatMap { conversations.optJSONObject(it)?.optJSONArray("messages")?.let { arr -> (0 until arr.length()).mapNotNull { j -> arr.optJSONObject(j)?.optString("id") } } ?: emptyList() }.toSet()
                            val newIncoming = (0 until fresh.length()).flatMap { fresh.optJSONObject(it)?.optJSONArray("messages")?.let { arr -> (0 until arr.length()).mapNotNull { j -> arr.optJSONObject(j)?.takeIf { msg -> msg.optString("sender_type") != role && msg.optString("id") !in oldIds } } } ?: emptyList() }
                            conversations = fresh
                            if (newIncoming.isNotEmpty()) {
                                notice = "New customer message received."
                                runCatching {
                                    val sound = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
                                    android.media.RingtoneManager.getRingtone(dashboardContext, sound).play()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val swipePages = if (role == "contractor") listOf("leads", "purchases", "profile", "settings") else listOf("requests", "new_request", "settings")
    Column(Modifier.fillMaxSize().background(Paper)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).pointerInput(role, tab) {
                var horizontalTravel = 0f
                detectHorizontalDragGestures(
                    onDragStart = { horizontalTravel = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        horizontalTravel += dragAmount
                        change.consume()
                    },
                    onDragEnd = {
                        if (kotlin.math.abs(horizontalTravel) > 56f && tab in swipePages) {
                            val currentIndex = swipePages.indexOf(tab)
                            val nextIndex = (currentIndex + if (horizontalTravel < 0f) 1 else -1)
                                .coerceIn(0, swipePages.lastIndex)
                            if (nextIndex != currentIndex) tab = swipePages[nextIndex]
                        }
                    }
                )
            }
        ) {
        Column(Modifier.fillMaxWidth()) {
            Surface(color = Ink, shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF5B2819), Color(0xFFE66A35)))).padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (role == "customer") "YOUR HOME PROJECTS" else "YOUR BUSINESS. YOUR NEXT JOB.", color = Color(0xFFFFD8C4), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.3.sp)
                        Text(if (role == "customer") "Your home projects" else "Contractor dashboard", color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                        Text(email, color = White, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                    }
                    TextButton(onClick = { tab = "settings" }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) { Text("Settings", color = White, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                    Button(onClick = onSignOut, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFFAF4), contentColor = Color(0xFF6A625A)), shape = RoundedCornerShape(50.dp), contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)) { Text("Log Out", fontWeight = FontWeight.Bold) }
                }
            }
            if (role == "contractor") {
                Row(Modifier.fillMaxWidth().background(Color(0xFFECE6DC), RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(Triple("Credit balance", "$" + String.format("%.2f", walletCents / 100.0), true), Triple("Available leads", leads.length().toString(), false), Triple("Purchased leads", purchases.length().toString(), false)).forEach { stat ->
                        Surface(color = if (stat.third) Ink else White, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(vertical = 10.dp, horizontal = 8.dp)) {
                                Text(stat.first.uppercase(), color = if (stat.third) Color(0xFFAAA49B) else Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(stat.second, color = if (stat.third) White else Ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        if (notice.isNotBlank()) Text(notice, color = Color(0xFF16734B), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        if (error.isNotBlank()) Text(error, color = Color(0xFFB42318), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        selectedLeadToBuy?.let { lead ->
            AlertDialog(
                onDismissRequest = { selectedLeadToBuy = null },
                title = { Text("Buy exclusive lead?") },
                text = { Text("Purchase this " + lead.optString("service_category") + " lead for $" + String.format("%.2f", lead.optLong("price_cents") / 100.0) + "? The amount will be deducted from your ZELPX credit balance. Customer contact details are revealed only after confirmed purchase.") },
                confirmButton = {
                    TextButton(onClick = {
                        val leadId = lead.optString("id")
                        selectedLeadToBuy = null
                        loading = true
                        io.execute {
                            val result = runCatching { auth.buyLead(leadId); "Lead purchased successfully." }
                            postToUi {
                                loading = false
                                result.onSuccess { notice = it; tab = "purchases"; refresh() }
                                    .onFailure { error = it.message ?: "Lead purchase failed." }
                            }
                        }
                    }) { Text("Confirm purchase", color = Orange) }
                },
                dismissButton = { TextButton(onClick = { selectedLeadToBuy = null }) { Text("Cancel", color = Muted) } }
            )
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Orange) }
            tab == "settings" -> NativeAppSettings(onBack = { tab = if (role == "contractor") "leads" else "requests" })
            role == "customer" && tab == "new_request" -> {
                NativeCustomerRequestForm(
                    auth = auth,
                    io = io,
                    postToUi = postToUi,
                    onSubmitted = {
                        notice = "Your service request was submitted successfully."
                        tab = "requests"
                        refresh()
                    }
                )
            }
            role == "customer" && tab == "requests" -> {
                if (requests.length() == 0) EmptyNativeState("No service requests yet", "Your submitted home projects will appear here.")
                else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    for (i in 0 until requests.length()) {
                        val item = requests.optJSONObject(i) ?: continue
                        NativeDataCard(
                            title = item.optString("service_type").ifBlank { "Home service request" },
                            subtitle = item.optString("property_address").ifBlank { item.optString("status").replaceFirstChar { c -> c.uppercase() } },
                            details = item.optString("description").ifBlank { "Status: " + item.optString("status") },
                            trailing = item.optString("status").replace("_", " ").uppercase()
                        )
                    }
                }
            }
            role == "contractor" && tab == "wallet" -> {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Surface(color = White, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Column(Modifier.padding(18.dp)) {
                            Text("CREDIT BALANCE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                            Text("$" + String.format("%.2f", walletCents / 100.0), color = Ink, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 3.dp))
                            Text("Available funds for purchasing exclusive leads", color = Muted, fontSize = 12.sp)
                            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("25", "50", "100", "250").forEach { amount ->
                                    OutlinedButton(onClick = { creditAmount = amount }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                                        Text("$" + amount, color = Orange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            OutlinedTextField(value = creditAmount, onValueChange = { creditAmount = it }, label = { Text("Add credits (USD)") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true)
                            Button(enabled = !checkoutBusy, onClick = {
                                val dollars = creditAmount.toBigDecimalOrNull()
                                if (dollars == null || dollars < java.math.BigDecimal("10.00") || dollars > java.math.BigDecimal("10000.00") || dollars.scale().coerceAtLeast(0) > 2) {
                                    error = "Enter an amount from $10 to $10,000 with no more than 2 decimal places."
                                } else {
                                    checkoutBusy = true
                                    io.execute {
                                        val checkout = runCatching { auth.createCreditCheckoutSession(dollars.movePointRight(2).longValueExact()) }
                                        postToUi {
                                            checkout.onSuccess { data ->
                                                val checkoutUrl = data.optString("url")
                                                if (checkoutUrl.startsWith("https://checkout.stripe.com/")) {
                                                    runCatching {
                                                        hostActivity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(checkoutUrl)))
                                                        notice = "Secure Stripe checkout opened. Return to ZELPX after payment to refresh your balance."
                                                    }.onFailure { error = it.message ?: "Could not open Stripe checkout." }
                                                } else {
                                                    error = data.optString("error").ifBlank { "Stripe did not return a valid checkout link." }
                                                }
                                                checkoutBusy = false
                                            }.onFailure { checkoutBusy = false; error = it.message ?: "Could not start secure payment." }
                                        }
                                    }
                                }
                            }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Text(if (checkoutBusy) "Preparing secure payment…" else "Add Money")
                            }
                            Text("Minimum $10 · Maximum $10,000. Pay securely inside ZELPX. Credits are added after Stripe confirms payment.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                            OutlinedButton(onClick = { refresh() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Refresh balance", color = Orange) }
                        }
                    }
                }
            }
            role == "contractor" && tab == "leads" -> {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Surface(color = White, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp)) {
                        Column(Modifier.padding(15.dp)) {
                            Text("BACKGROUND LEAD ALERTS", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.7.sp)
                            Text("Lead notifications are configured automatically when notification permission has been granted. No manual setup button is required.", color = Ink, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 5.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { tab = "messages" }, modifier = Modifier.weight(1f)) { Text("Messages", color = Orange) }
                        OutlinedButton(onClick = { tab = "wallet" }, modifier = Modifier.weight(1f)) { Text("Wallet history", color = Orange) }
                    }
                    Text("ADD CREDITS (USD)", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, modifier = Modifier.padding(bottom = 8.dp))
                    OutlinedTextField(value = creditAmount, onValueChange = { creditAmount = it }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Button(enabled = !checkoutBusy, onClick = {
                        val dollars = creditAmount.toBigDecimalOrNull()
                        if (dollars == null || dollars < java.math.BigDecimal("10.00") || dollars > java.math.BigDecimal("10000.00") || dollars.scale().coerceAtLeast(0) > 2) {
                            error = "Enter an amount from $10 to $10,000 with no more than 2 decimal places."
                        } else {
                            checkoutBusy = true
                            io.execute {
                                val checkout = runCatching { auth.createCreditCheckoutSession(dollars.movePointRight(2).longValueExact()) }
                                postToUi {
                                    checkout.onSuccess { data ->
                                        val checkoutUrl = data.optString("url")
                                        if (checkoutUrl.startsWith("https://checkout.stripe.com/")) {
                                            runCatching {
                                                hostActivity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(checkoutUrl)))
                                                notice = "Secure Stripe checkout opened. Return to ZELPX after payment to refresh your balance."
                                            }.onFailure { error = it.message ?: "Could not open Stripe checkout." }
                                        } else {
                                            error = data.optString("error").ifBlank { "Stripe did not return a valid checkout link." }
                                        }
                                        checkoutBusy = false
                                    }.onFailure { checkoutBusy = false; error = it.message ?: "Could not start secure payment." }
                                }
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                        Text(if (checkoutBusy) "Preparing secure payment…" else "Add Credits")
                    }
                    Text("Minimum $10 · Maximum $10,000. Secure in-app payment.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                    OutlinedTextField(value = leadSearch, onValueChange = { leadSearch = it }, label = { Text("Search service, ZIP or details") }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = leadStatusFilter == "available", onClick = { leadStatusFilter = "available" }, label = { Text("Available") })
                        FilterChip(selected = leadStatusFilter == "sold", onClick = { leadStatusFilter = "sold" }, label = { Text("Sold") })
                        FilterChip(selected = leadStatusFilter == "all", onClick = { leadStatusFilter = "all" }, label = { Text("All") })
                    }
                    val categoryNames = (0 until leads.length()).mapNotNull { leads.optJSONObject(it)?.optString("service_category")?.takeIf(String::isNotBlank) }.distinct().sorted()
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = leadCategoryFilter.isBlank(), onClick = { leadCategoryFilter = "" }, label = { Text("All services") })
                        categoryNames.forEach { category -> FilterChip(selected = leadCategoryFilter == category, onClick = { leadCategoryFilter = category }, label = { Text(category, maxLines = 1) }) }
                    }
                    if (leads.length() == 0) EmptyNativeState("No available leads", "New opportunities will appear here when they are published.")
                    var visibleCount = 0
                    for (i in 0 until leads.length()) {
                        val item = leads.optJSONObject(i) ?: continue
                        val id = item.optString("id")
                        val title = item.optString("service_category").ifBlank { "Home service" }
                        val haystack = (title + " " + item.optString("zip_code") + " " + item.optString("description") + " " + item.optString("urgency")).lowercase()
                        if (leadStatusFilter != "all" && item.optString("status") != leadStatusFilter) continue
                        if (leadCategoryFilter.isNotBlank() && title != leadCategoryFilter) continue
                        if (leadSearch.isNotBlank() && !haystack.contains(leadSearch.trim().lowercase())) continue
                        visibleCount++
                        val price = item.optLong("price_cents")
                        val descriptionParts = splitNativeLeadDescription(item.optString("description"))
                        val ownsPurchase = (0 until purchases.length()).any { purchases.optJSONObject(it)?.optString("lead_id") == id }
                        val visibleDescription = buildString {
                            append(descriptionParts.first.ifBlank { "Project details available after purchase." })
                            if (ownsPurchase && descriptionParts.second.isNotBlank()) {
                                append("\n\nAdditional customer notes:\n")
                                append(descriptionParts.second)
                            }
                        }
                        val postedDate = item.optString("created_at").takeIf { it.isNotBlank() }?.let {
                            runCatching { java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US).format(java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).parse(it) ?: java.util.Date()) }.getOrNull()
                        }.orEmpty()
                        val categoryKey = title.lowercase()
                        val serviceSelected = categoryKey in selectedServiceNames
                        val licenseEligible = categoryKey in licenseEligibleNames
                        NativeLeadCard(
                            title = title,
                            zipCode = item.optString("zip_code"),
                            serviceState = item.optString("service_state"),
                            price = "$" + String.format("%.2f", price / 100.0),
                            status = item.optString("status"),
                            urgency = item.optString("urgency"),
                            postedDate = postedDate,
                            details = visibleDescription,
                            packageServices = item.optJSONArray("package_services")?.let { services ->
                                (0 until services.length()).map { services.optString(it) }.filter { it.isNotBlank() }
                            } ?: emptyList(),
                            onBuy = { selectedLeadToBuy = item }
                        )
                    }
                }
            }
            role == "contractor" && tab == "profile" -> {
                NativeContractorProfile(auth = auth, io = io, postToUi = postToUi, onSaved = { notice = it; refresh() })
            }
            role == "contractor" && tab == "purchases" -> {
                if (purchases.length() == 0) EmptyNativeState("No purchased leads", "Your purchased leads will be listed here.")
                else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    for (i in 0 until purchases.length()) {
                        val item = purchases.optJSONObject(i) ?: continue
                        val purchasedId = item.optString("lead_id")
                        val purchaseConversation = (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }.firstOrNull { it.optString("lead_id") == purchasedId }
                        val purchaseMessages = purchaseConversation?.optJSONArray("messages") ?: org.json.JSONArray()
                        val purchaseUnread = (0 until purchaseMessages.length()).count { j ->
                            val message = purchaseMessages.optJSONObject(j) ?: return@count false
                            message.optString("sender_type") == "customer" && message.isNull("contractor_read_at")
                        }
                        val leadSummary = (0 until leads.length()).mapNotNull { leads.optJSONObject(it) }
                            .firstOrNull { it.optString("id") == purchasedId }
                        val contact = purchaseContacts[purchasedId]
                        NativePurchasedLeadCard(
                            title = if (item.optString("lead_type") == "lead_package") "Multi-Service Home Project" else item.optString("service_category").ifBlank { leadSummary?.optString("service_category").orEmpty().ifBlank { "Purchased lead" } },
                            zipCode = item.optString("zip_code").ifBlank { leadSummary?.optString("zip_code").orEmpty() },
                            serviceState = item.optString("service_state").ifBlank { leadSummary?.optString("service_state").orEmpty() },
                            price = "$" + String.format("%.2f", item.optLong("price_cents") / 100.0),
                            urgency = item.optString("urgency").ifBlank { leadSummary?.optString("urgency").orEmpty() },
                            postedDate = item.optString("purchased_at"),
                            details = item.optString("description").ifBlank { leadSummary?.optString("description").orEmpty() },
                            packageServices = item.optJSONArray("package_services")?.let { services ->
                                (0 until services.length()).map { services.optString(it) }.filter { it.isNotBlank() }
                            } ?: leadSummary?.optJSONArray("package_services")?.let { services ->
                                (0 until services.length()).map { services.optString(it) }.filter { it.isNotBlank() }
                            } ?: emptyList(),
                            unreadCount = purchaseUnread,
                            contactLoading = contactLoadingId == purchasedId,
                            contactDetails = contact?.let { data ->
                                listOf(
                                    "Customer: " + data.optString("customer_name"),
                                    "Phone: " + data.optString("phone"),
                                    "Email: " + data.optString("email"),
                                    "Street: " + data.optString("street_address"),
                                    "City: " + data.optString("city"),
                                    "State: " + data.optString("state"),
                                    "ZIP: " + data.optString("zip_code")
                                ).filter { !it.endsWith(": ") }.joinToString("\n")
                            },
                            onViewContact = {
                                contactLoadingId = purchasedId
                                io.execute {
                                    val details = runCatching { auth.getPurchasedLeadContact(purchasedId) }
                                    postToUi {
                                        contactLoadingId = ""
                                        details.onSuccess { data -> purchaseContacts = purchaseContacts + (purchasedId to data) }
                                            .onFailure { error = it.message ?: "Could not load customer contact details." }
                                    }
                                }
                            },
                            onOpenConversation = {
                                loading = true
                                io.execute {
                                    val opened = runCatching { auth.openContractorConversation(purchasedId) }
                                    postToUi {
                                        loading = false
                                        opened.onSuccess { id ->
                                            selectedConversationId = id
                                            tab = "messages"
                                            refresh()
                                        }.onFailure { error = it.message ?: "Could not open conversation." }
                                    }
                                }
                            }
                        )
                    }
                }
            }
            tab == "messages" -> {
                val selected = (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == selectedConversationId }
                if (selected == null) {
                    if (conversations.length() == 0) EmptyNativeState("No conversations yet", "Messages about your ZELPX projects will appear here after a lead is purchased.")
                    else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        for (i in 0 until conversations.length()) {
                            val chat = conversations.optJSONObject(i) ?: continue
                            val msgs = chat.optJSONArray("messages") ?: org.json.JSONArray()
                            val latest = msgs.optJSONObject(msgs.length() - 1)
                            OutlinedButton(onClick = {
                                selectedConversationId = chat.optString("id")
                                io.execute { runCatching { auth.markNativeConversationRead(role, chat.optString("id")) } }
                            }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text("Project conversation", color = Ink, fontWeight = FontWeight.Bold)
                                    Text(latest?.optString("message").orEmpty().ifBlank { "Open messages" }, color = Muted, maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        TextButton(onClick = { selectedConversationId = "" }) { Text("← All conversations", color = Orange) }
                        val msgs = selected.optJSONArray("messages") ?: org.json.JSONArray()
                        Column(Modifier.fillMaxWidth()) {
                            for (i in 0 until msgs.length()) {
                                val msg = msgs.optJSONObject(i) ?: continue
                                Surface(color = if (msg.optString("sender_type") == role) Color(0xFFFFE8DC) else White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(if (msg.optString("message").startsWith("[[ZELPX_AUDIO:")) "Audio message removed." else msg.optString("message"), color = Ink, fontSize = 14.sp)
                                        Text(msg.optString("created_at"), color = Muted, fontSize = 9.sp, modifier = Modifier.padding(top = 4.dp))
                                        if (role == "contractor" && msg.optString("sender_type") == "contractor" && !msg.isNull("customer_read_at")) {
                                            Text("Read by customer", color = Muted, fontSize = 9.sp)
                                        }
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = messageDraft, onValueChange = { messageDraft = it.take(5000) }, modifier = Modifier.weight(1f), placeholder = { Text("Write a message") }, maxLines = 3)
                            Spacer(Modifier.width(8.dp))
                            Button(enabled = messageDraft.isNotBlank(), onClick = {
                                val textToSend = messageDraft
                                messageDraft = ""
                                io.execute {
                                    val sent = runCatching { auth.sendNativeMessage(role, selectedConversationId, textToSend); auth.markNativeConversationRead(role, selectedConversationId); auth.loadNativeConversations(role) }
                                    postToUi { sent.onSuccess { conversations = it }.onFailure { error = it.message ?: "Message could not be sent."; messageDraft = textToSend } }
                                }
                            }) { Text("Send") }
                        }
                    }
                }
            }
        }
        }
        if (role == "contractor") {
            Surface(color = Color(0xFFFFFDFA), shadowElevation = 10.dp, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Triple("leads", "⌕", "All leads"), Triple("purchases", "▤", "My purchases"), Triple("profile", "♙", "My company")).forEach { item ->
                        val active = tab == item.first
                        Column(Modifier.weight(1f).background(if (active) Color(0xFFFFF0E7) else Color.Transparent, RoundedCornerShape(18.dp)).clickable { tab = item.first }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(item.second, color = if (active) Color(0xFFB65A2A) else Muted, fontSize = 22.sp)
                            Text(item.third, color = if (active) Color(0xFFB65A2A) else Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun NativeAppSettings(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("zelpx_app_preferences", android.content.Context.MODE_PRIVATE) }
    var voiceAlerts by remember { mutableStateOf(prefs.getBoolean("voice_alerts_enabled", true)) }
    var leadAlerts by remember { mutableStateOf(prefs.getBoolean("lead_alerts_enabled", true)) }
    var messageAlerts by remember { mutableStateOf(prefs.getBoolean("message_alerts_enabled", true)) }
    var accountAlerts by remember { mutableStateOf(prefs.getBoolean("account_alerts_enabled", true)) }
    var soundAlerts by remember { mutableStateOf(prefs.getBoolean("sound_alerts_enabled", true)) }
    var testStatus by remember { mutableStateOf("") }

    fun save(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    fun openAndroidNotificationSettings() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
        context.startActivity(intent)
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)) { Text("← Back", color = Orange) }
        Text("App settings", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Personalize ZELPX notifications and behavior on this phone.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
        Surface(color = White, shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp)) {
                Text("VOICE & SOUND", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                SettingsSwitchRow("Voice announcements", "Read supported alerts using this phone’s default text-to-speech voice and language.", voiceAlerts) {
                    voiceAlerts = it; save("voice_alerts_enabled", it)
                }
                SettingsSwitchRow("Notification sounds", "Allow ZELPX notification sounds. Choose the actual tone in Android settings.", soundAlerts) {
                    soundAlerts = it; save("sound_alerts_enabled", it)
                }
                OutlinedButton(onClick = {
                    testStatus = "Starting the phone’s default speech voice…"
                    val engineRef = java.util.concurrent.atomic.AtomicReference<android.speech.tts.TextToSpeech?>()
                    val engine = android.speech.tts.TextToSpeech(context) { status ->
                        if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                            engineRef.get()?.speak("ZELPX voice announcement test.", android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "zelpx-voice-test")
                            testStatus = "Voice test requested using the phone’s current default voice."
                        } else testStatus = "Text-to-speech is not available on this phone."
                    }
                    engineRef.set(engine)
                    engine.setSpeechRate(1.0f)
                }, modifier = Modifier.fillMaxWidth()) { Text("Test phone voice") }
                if (testStatus.isNotBlank()) Text(testStatus, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp))
                OutlinedButton(onClick = { openAndroidNotificationSettings() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose notification sound in Android settings", color = Orange)
                }
            }
        }
        Surface(color = White, shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Column(Modifier.padding(15.dp)) {
                Text("ALERT TYPES", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                SettingsSwitchRow("New lead alerts", "New opportunities and published service requests.", leadAlerts) {
                    leadAlerts = it; save("lead_alerts_enabled", it)
                }
                SettingsSwitchRow("Message alerts", "New messages in your ZELPX conversations.", messageAlerts) {
                    messageAlerts = it; save("message_alerts_enabled", it)
                }
                SettingsSwitchRow("Account activity", "Profile, license review, and account status updates.", accountAlerts) {
                    accountAlerts = it; save("account_alerts_enabled", it)
                }
            }
        }
        Text("Notification delivery also depends on Android permission and battery settings. You can change the phone’s notification tone, vibration, and app permissions at any time in Android settings.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 12.dp, bottom = 18.dp))
    }
}

@Composable
private fun SettingsSwitchRow(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun NativeCustomerRequestForm(
    auth: NativeAuthRepository,
    io: java.util.concurrent.ExecutorService,
    postToUi: ((() -> Unit) -> Unit),
    onSubmitted: () -> Unit
) {
    val services = listOf(
        "Bathroom Remodeling", "Kitchen Remodeling", "Tile Installation", "Flooring Installation",
        "Carpet Installation", "Drywall & Framing", "Concrete & Foundation", "Roofing", "Gutters",
        "Painting", "Doors & Windows", "Decks & Fences", "Plumbing", "Electrical", "HVAC",
        "Water Heater", "Appliance Installation", "Appliance Maintenance", "Carpentry", "Garage Door",
        "Insulation", "House Cleaning", "Office Cleaning", "Basement Cleaning", "Deep Cleaning",
        "Move-in / Move-out Cleaning", "Post-Construction Cleaning", "Window Cleaning",
        "Carpet & Upholstery Cleaning", "Pressure Washing", "Handyman", "Junk Removal",
        "Landscaping", "Artificial Turf Installation", "Lawn Care", "Tree Service", "Irrigation",
        "Snow Removal", "Pool Service", "Moving", "Pest Control", "Other"
    )
    var service by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var preferred by remember { mutableStateOf("") }
    var budgetChoice by remember { mutableStateOf("not_decided") }
    var budget by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var profileSummary by remember { mutableStateOf("Checking verified phone and home address…") }
    var error by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        io.execute {
            val result = runCatching { auth.loadCustomerRequestContext() }
            postToUi {
                loading = false
                result.onSuccess { p ->
                    val phoneOk = p.optString("phone_verified_at").isNotBlank() &&
                        p.optString("phone_verified_number").isNotBlank() &&
                        p.optString("phone_verified_number") == p.optString("phone")
                    val addressOk = p.optString("customer_address_verified_at").isNotBlank() &&
                        p.optString("customer_address").isNotBlank()
                    ready = phoneOk && addressOk
                    profileSummary = (if (phoneOk) "Phone verified" else "Phone verification required") +
                        " · " + (if (addressOk) "Home address verified" else "Verified home address required") +
                        if (addressOk) "\\n" + p.optString("customer_address") + ", " +
                            p.optString("customer_city") + ", " + p.optString("customer_state") +
                            " " + p.optString("customer_zip_code") else ""
                }.onFailure { error = it.message ?: "Could not check your customer profile." }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("Request a Service", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Tell us what work you need. Your verified profile address will be used for this request.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 5.dp, bottom = 12.dp))
        Surface(color = White, shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(Modifier.padding(13.dp)) {
                if (loading) CircularProgressIndicator(color = Orange, modifier = Modifier.size(22.dp))
                else Text(profileSummary, color = if (ready) Color(0xFF16734B) else Color(0xFF9A4D16), fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Text("SERVICE TYPE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 12.dp)) {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth(), enabled = !loading) {
                Text(if (service.isBlank()) "Choose a service" else service, modifier = Modifier.weight(1f), color = Ink)
                Text("⌄", color = Orange)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                services.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { service = item; menu = false }) }
            }
        }
        Text("JOB DETAILS", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = details, onValueChange = { details = it.take(5000) }, modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 12.dp), minLines = 4, placeholder = { Text("Describe the work, project size, materials, and anything contractors should know.") })
        Text("PREFERRED TIME (OPTIONAL)", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = preferred, onValueChange = { preferred = it.take(120) }, modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 12.dp), singleLine = true, placeholder = { Text("e.g. Weekdays after 3 PM") })
        Text("PROJECT BUDGET", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        listOf("not_decided" to "We can agree on a price", "pricing_guidance" to "I’d like to discuss pricing", "customer_entered" to "I know my budget").forEach { (value, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = budgetChoice == value, onClick = { budgetChoice = value })
                Text(label, color = Ink, fontSize = 13.sp)
            }
        }
        if (budgetChoice == "customer_entered") {
            OutlinedTextField(value = budget, onValueChange = { budget = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) }, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), singleLine = true, label = { Text("Budget in USD") })
        }
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 8.dp)) {
            Checkbox(checked = consent, onCheckedChange = { consent = it })
            Text("I agree that ZELPX may share this service request and the information needed to respond with relevant service professionals under the service-sharing terms.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))
        }
        if (error.isNotBlank()) Text(error, color = Color(0xFFB42318), fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        Button(
            onClick = {
                error = ""
                val cents = if (budgetChoice == "customer_entered") runCatching {
                    val amount = budget.toBigDecimal()
                    require(amount > java.math.BigDecimal.ZERO && amount.scale().coerceAtMost(2) == amount.scale()) 
                    amount.movePointRight(2).longValueExact()
                }.getOrNull() else null
                if (budgetChoice == "customer_entered" && cents == null) {
                    error = "Enter a valid budget with up to 2 decimal places."
                } else {
                    submitting = true
                    io.execute {
                        val result = runCatching { auth.submitCustomerServiceRequest(service, details, preferred, budgetChoice, cents, consent) }
                        postToUi {
                            submitting = false
                            result.onSuccess { onSubmitted() }.onFailure { error = it.message ?: "Could not submit your request." }
                        }
                    }
                }
            },
            enabled = !loading && ready && !submitting && service.isNotBlank() && details.isNotBlank() && consent,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp)
        ) { Text(if (submitting) "Submitting…" else "Submit Request") }
    }
}

private fun splitNativeLeadDescription(description: String): Pair<String, String> {
    val raw = description.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\r", "\n")
    val marker = Regex("(?im)(?:^|\\n)\\s*ADDITIONAL CUSTOMER NOTES\\s*\\n?")
    val match = marker.find(raw) ?: return Pair(raw.trim(), "")
    return Pair(raw.substring(0, match.range.first).trim(), raw.substring(match.range.last + 1).trim())
}

@Composable
private fun NativeLeadCard(
    title: String,
    zipCode: String,
    serviceState: String,
    price: String,
    status: String,
    urgency: String,
    postedDate: String,
    details: String,
    packageServices: List<String>,
    onBuy: () -> Unit
) {
    var expanded by remember(title, zipCode, postedDate) { mutableStateOf(false) }
    val available = status == "available"
    Surface(
        color = White,
        shape = RoundedCornerShape(22.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clickable { expanded = !expanded }.padding(start = 0.dp)) {
                Box(Modifier.width(4.dp).height(76.dp).background(Orange))
                Row(
                    Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text("ZIP " + zipCode.ifBlank { "Area not specified" }, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(price, color = Color(0xFFC2410C), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.background(Color(0xFFFFF0E8), RoundedCornerShape(50.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
                        Text(if (expanded) "−" else "＋", color = Muted, fontSize = 18.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            if (expanded) {
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, bottom = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = if (available) Color(0xFFE3F5EC) else Color(0xFFFDEBE8), shape = RoundedCornerShape(50.dp)) {
                            Text(if (available) "Available" else "Sold", color = if (available) Color(0xFF0F8A5F) else Color(0xFFC2321F), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                        }
                        if (urgency.equals("urgent", true)) {
                            Surface(color = Color(0xFFFFF0E8), shape = RoundedCornerShape(50.dp)) {
                                Text("Urgent", color = Color(0xFFC2410C), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                            }
                        }
                        if (available) {
                            Surface(color = Color(0xFFF1ECE3), shape = RoundedCornerShape(50.dp)) {
                                Text("Contact details protected", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                            }
                        }
                    }
                    Text("WORK DETAILS", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp, bottom = 5.dp))
                    Text(details, color = Ink, fontSize = 13.sp, lineHeight = 19.sp)
                    if (packageServices.isNotEmpty()) {
                        Text("PACKAGE SERVICES", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        Text(packageServices.joinToString(" · "), color = Ink, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 14.dp).background(Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            listOf(serviceState, postedDate.takeIf { it.isNotBlank() }?.let { "Posted $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                            color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        if (available) {
                            Button(onClick = onBuy, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp)) {
                                Text("View & Buy Lead", fontSize = 12.sp)
                            }
                        } else {
                            Text("Already purchased · details private", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

private val nativeUsStates = listOf(
    "Alabama" to "AL", "Alaska" to "AK", "Arizona" to "AZ", "Arkansas" to "AR", "California" to "CA",
    "Colorado" to "CO", "Connecticut" to "CT", "Delaware" to "DE", "Florida" to "FL", "Georgia" to "GA",
    "Hawaii" to "HI", "Idaho" to "ID", "Illinois" to "IL", "Indiana" to "IN", "Iowa" to "IA",
    "Kansas" to "KS", "Kentucky" to "KY", "Louisiana" to "LA", "Maine" to "ME", "Maryland" to "MD",
    "Massachusetts" to "MA", "Michigan" to "MI", "Minnesota" to "MN", "Mississippi" to "MS", "Missouri" to "MO",
    "Montana" to "MT", "Nebraska" to "NE", "Nevada" to "NV", "New Hampshire" to "NH", "New Jersey" to "NJ",
    "New Mexico" to "NM", "New York" to "NY", "North Carolina" to "NC", "North Dakota" to "ND", "Ohio" to "OH",
    "Oklahoma" to "OK", "Oregon" to "OR", "Pennsylvania" to "PA", "Rhode Island" to "RI", "South Carolina" to "SC",
    "South Dakota" to "SD", "Tennessee" to "TN", "Texas" to "TX", "Utah" to "UT", "Vermont" to "VT",
    "Virginia" to "VA", "Washington" to "WA", "West Virginia" to "WV", "Wisconsin" to "WI", "Wyoming" to "WY"
)

@Composable
private fun NativeStateSelector(label: String, selectedCode: String, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = nativeUsStates.firstOrNull { it.second == selectedCode }?.first ?: "Select state"
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label.uppercase(), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 5.dp))
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 15.dp)) {
                Text(selectedName, color = Ink, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                Text("⌄", color = Muted)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                nativeUsStates.forEach { (name, code) ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { onSelected(code); expanded = false })
                }
            }
        }
    }
}

@Composable
private fun NativeRadiusSelector(selected: String, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text("SERVICE RADIUS", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 5.dp))
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 15.dp)) {
                Text("$selected miles", color = Ink, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                Text("⌄", color = Muted)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                listOf(10, 25, 50, 100, 150, 250).forEach { miles ->
                    DropdownMenuItem(text = { Text("$miles miles") }, onClick = { onSelected(miles.toString()); expanded = false })
                }
            }
        }
    }
}

@Composable
private fun NativePurchasedLeadCard(
    title: String,
    zipCode: String,
    serviceState: String,
    price: String,
    urgency: String,
    postedDate: String,
    details: String,
    packageServices: List<String>,
    unreadCount: Int,
    contactLoading: Boolean,
    contactDetails: String?,
    onViewContact: () -> Unit,
    onOpenConversation: () -> Unit
) {
    var expanded by remember(title, zipCode, postedDate) { mutableStateOf(false) }
    Surface(
        color = White,
        shape = RoundedCornerShape(22.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clickable { expanded = !expanded }) {
                Box(Modifier.width(4.dp).height(76.dp).background(Orange))
                Row(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text("ZIP " + zipCode.ifBlank { "Area not specified" }, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(price, color = Color(0xFFC2410C), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.background(Color(0xFFFFF0E8), RoundedCornerShape(50.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
                        Text(if (expanded) "−" else "＋", color = Muted, fontSize = 18.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            if (expanded) {
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, bottom = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = Color(0xFFE3F5EC), shape = RoundedCornerShape(50.dp)) {
                            Text("Purchased", color = Color(0xFF0F8A5F), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                        }
                        if (unreadCount > 0) Surface(color = Color(0xFFFFF0E8), shape = RoundedCornerShape(50.dp)) {
                            Text("🔔 $unreadCount new", color = Color(0xFFC2410C), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                        }
                        if (urgency.equals("urgent", true)) Surface(color = Color(0xFFFFF0E8), shape = RoundedCornerShape(50.dp)) {
                            Text("Urgent", color = Color(0xFFC2410C), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                        }
                    }
                    if (details.isNotBlank()) {
                        Text("WORK DETAILS", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp, bottom = 5.dp))
                        Text(details, color = Ink, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                    if (packageServices.isNotEmpty()) {
                        Text("PACKAGE SERVICES", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        Text(packageServices.joinToString(" · "), color = Ink, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Text(listOf(serviceState, postedDate.takeIf { it.isNotBlank() }?.let { "Purchased $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                        color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                    if (contactDetails != null) {
                        Text("CUSTOMER CONTACT", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                        Text(contactDetails, color = Ink, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 5.dp, bottom = 8.dp))
                    }
                    Button(onClick = onViewContact, enabled = !contactLoading, modifier = Modifier.fillMaxWidth()) {
                        Text(if (contactLoading) "Loading contact…" else if (contactDetails == null) "View customer contact details" else "Refresh customer contact")
                    }
                    OutlinedButton(onClick = onOpenConversation, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("Open conversation", color = Orange)
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeDataCard(title: String, subtitle: String, details: String, trailing: String) {
    Surface(color = White, shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(trailing, color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(subtitle, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
            Text(details, color = Ink, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun EmptyNativeState(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(title, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(description, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun ZELPXHome(onCustomer: () -> Unit, onContractor: () -> Unit, onBrowse: () -> Unit) {
    var serviceQuery by remember { mutableStateOf("") }
    var zipCode by remember { mutableStateOf("") }
    var expandedFaq by remember { mutableStateOf(-1) }
    val categories = listOf(
        "🧱" to "Tile Installation",
        "🪵" to "Flooring",
        "🎨" to "Painting",
        "🪚" to "Cabinets, Doors & Trim",
        "⚡" to "Electrical",
        "❄️" to "Heating & Air (HVAC)",
        "🚰" to "Plumbing",
        "🔧" to "Appliance Maintenance",
        "🏠" to "Home Repairs",
        "🧹" to "House Cleaning",
        "🌳" to "Outdoor & Landscaping",
        "🪟" to "Windows & Doors"
    )
    val questions = listOf(
        "Is it free for homeowners?" to "Yes. Requesting a pro costs you nothing.",
        "What happens after I send a request?" to "Your request enters the ZELPX review and publishing process. Once published, eligible verified professionals can see it in Available Leads. One professional can purchase it. After the purchase, it is marked Sold and is no longer offered to other professionals.",
        "Can more than one pro buy my request?" to "No. Each lead is sold to one professional only. After a successful purchase, it is marked Sold and cannot be purchased again by another professional.",
        "Does every professional need verification?" to "Professionals must complete ZELPX verification before they can purchase leads. Work that requires a state license must be handled by an appropriately licensed professional. Requirements depend on the state and type of work.",
        "How does a professional buy a lead?" to "Joining is free. After completing the required verification and approval, a professional can browse Available Leads, see the price and purchase a request. A successful purchase gives that professional exclusive access to the lead.",
        "Who makes the agreement for the actual work?" to "The homeowner and the professional make their own agreement directly, including the scope, price, schedule and payment for the work. ZELPX provides the marketplace tools and is not the contractor performing the job."
    )
    Surface(color = Paper, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("ZELPX", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                Text("LOCAL PROS", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            }
            Surface(color = Ink, shape = RoundedCornerShape(26.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(22.dp)) {
                    Text("●  AN EXCLUSIVE HOME-SERVICE LEAD MARKETPLACE", color = Color(0xFFFFB18C), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .7.sp)
                    Text("Post a project. Get one pro.", color = White, fontSize = 34.sp, lineHeight = 39.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 18.dp))
                    Text("ZELPX brings homeowners and verified service professionals together. Homeowners post a job. Approved pros browse available requests and one pro can purchase each request exclusively. No resale to another pro.", color = Color(0xFFE7DCD4), fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 12.dp))
                    Text("WHAT DO YOU NEED HELP WITH?", color = Color(0xFFFFB18C), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp))
                    OutlinedTextField(value = serviceQuery, onValueChange = { serviceQuery = it }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, placeholder = { Text("e.g. painting, tile, plumbing") }, shape = RoundedCornerShape(13.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = White, focusedContainerColor = White, unfocusedTextColor = Ink, focusedTextColor = Ink, unfocusedBorderColor = Color(0xFFDED6CC), focusedBorderColor = Orange))
                    Text("ZIP CODE", color = Color(0xFFFFB18C), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                    OutlinedTextField(value = zipCode, onValueChange = { zipCode = it.filter(Char::isDigit).take(5) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, placeholder = { Text("Enter ZIP code") }, shape = RoundedCornerShape(13.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = White, focusedContainerColor = White, unfocusedTextColor = Ink, focusedTextColor = Ink, unfocusedBorderColor = Color(0xFFDED6CC), focusedBorderColor = Orange))
                    Button(onClick = onBrowse, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange), shape = RoundedCornerShape(13.dp)) { Text("Find a pro  →", fontWeight = FontWeight.Bold) }
                    Text("✓ Local service pros     ✓ Simple project requests     ✓ One place to manage it", color = Color(0xFFD8D2C9), fontSize = 10.sp, modifier = Modifier.padding(top = 13.dp))
                }
            }
            Text("MULTI-SERVICE PACKAGES", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 28.dp))
            Text("Build one complete home project package.", color = Ink, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
            Text("Combine at least two services into one Multi-Service Home Project request. For a single service, use the regular service request.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            categories.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { item ->
                        Surface(color = White, shape = RoundedCornerShape(15.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.weight(1f).clickable { onBrowse() }) {
                            Column(Modifier.padding(13.dp)) {
                                Text(item.first, fontSize = 22.sp)
                                Text(item.second, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(9.dp))
            }
            Button(onClick = onBrowse, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) { Text("Explore all services  →") }

            Text("HOW ZELPX WORKS", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 30.dp))
            Text("Two sides. One clear process.", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
            Text("ZELPX is the marketplace and matching tool. The homeowner and the professional make their work agreement directly with each other.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            InfoPanel("FOR HOMEOWNERS", "Post your project", listOf("Post your project and describe the work", "Your request is reviewed before it is published", "Verified pros can see the request as Available", "Only one pro can purchase that request", "You and the pro discuss the job and sign your own agreement"))
            Spacer(Modifier.height(10.dp))
            InfoPanel("FOR SERVICE PROFESSIONALS", "Find exclusive opportunities", listOf("Complete ZELPX identity and business verification", "Browse Available Leads with service details and price", "Choose a request that fits your services and area", "Purchase it for exclusive access", "Once purchased, it is marked Sold and removed from Available", "Contact the homeowner and arrange the job directly"))

            Text("THE EXCLUSIVE-LEAD PROMISE", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 30.dp))
            Text("One lead. One buyer. No resale.", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
            Text("Every available request is offered for purchase by eligible, verified pros. After one successful purchase, it is marked Sold and cannot be bought by another pro.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            InfoPanel("WHY ZELPX", "A request is never resold", listOf("One pro receives the request — not several pros at once", "The homeowner avoids calls from multiple buyers", "Pros pay for a request nobody else gets", "License and insurance information is on file for verification"))

            Text("WHAT ZELPX IS — AND IS NOT", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 30.dp))
            Text("A marketplace tool, not a contractor.", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
            Text("ZELPX helps a homeowner publish a service request and lets an eligible professional purchase exclusive access to that lead. The actual project agreement is made directly between them.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            InfoPanel("FOR HOMEOWNERS", "Your project, your agreement", listOf("Describe your project in about a minute", "Verified professionals can view your published request", "Only one professional can purchase it", "You agree on price, schedule and work directly with the professional"))
            Spacer(Modifier.height(10.dp))
            InfoPanel("FOR PROS", "Tools to grow your business", listOf("Free to join", "Pay only for requests you buy", "Only verified and approved professionals can purchase leads", "See the lead price before you buy", "Each lead is exclusive to the first successful buyer", "You arrange the project contract and payment directly with the homeowner"))

            Text("QUESTIONS", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 30.dp))
            Text("Good to know.", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp, bottom = 12.dp))
            questions.forEachIndexed { index, qa ->
                Surface(color = White, shape = RoundedCornerShape(13.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { expandedFaq = if (expandedFaq == index) -1 else index }) {
                    Column(Modifier.padding(15.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(qa.first, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(if (expandedFaq == index) "−" else "+", color = Orange, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                        if (expandedFaq == index) Text(qa.second, color = Muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 9.dp))
                    }
                }
            }
            Surface(color = Ink, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
                Column(Modifier.padding(22.dp)) {
                    Text("FOR SERVICE PROFESSIONALS", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Grow your business with better opportunities.", color = White, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                    Text("Join ZELPX to discover service requests, manage purchased leads and keep your customer conversations organized.", color = Color(0xFFD0CBC3), fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
                    Button(onClick = onContractor, modifier = Modifier.fillMaxWidth().padding(top = 14.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange)) { Text("Join as a pro  →") }
                }
            }
            Text("© 2026 ZELPX. All rights reserved.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 26.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Customer portal", color = Orange, fontSize = 11.sp, modifier = Modifier.clickable { onCustomer() })
                Text("Contractor portal", color = Orange, fontSize = 11.sp, modifier = Modifier.clickable { onContractor() })
            }
        }
    }
}

@Composable
private fun InfoPanel(label: String, heading: String, bullets: List<String>) {
    Surface(color = White, shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Text(label, color = Orange, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            Text(heading, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp, bottom = 10.dp))
            bullets.forEach { bullet ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    Text("✓", color = Color(0xFF167653), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(bullet, color = Muted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 8.dp).weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AudienceCard(eyebrow: String, title: String, description: String, action: String, onClick: () -> Unit, dark: Boolean) {
    val bg = if (dark) Ink else White
    Surface(color = bg, shape = RoundedCornerShape(22.dp), border = if (dark) null else androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Text(eyebrow, color = Orange, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            Text(title, color = if (dark) White else Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp))
            Text(description, color = if (dark) Color(0xFFC9C5BE) else Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                Text(action, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.ArrowForward, null, modifier = Modifier.size(16.dp))
            }
        }
    }
}


@Composable
private fun NativeContractorProfile(
    auth: NativeAuthRepository,
    io: java.util.concurrent.ExecutorService,
    postToUi: ((() -> Unit) -> Unit),
    onSaved: (String) -> Unit
) {
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var zipStatus by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var companyName by remember { mutableStateOf("") }
    var companyEmail by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var state by remember { mutableStateOf("") }
    var zip by remember { mutableStateOf("") }
    var radius by remember { mutableStateOf("25") }
    var hasLicense by remember { mutableStateOf("") }
    var licenseNumber by remember { mutableStateOf("") }
    var licenseState by remember { mutableStateOf("") }
    var licenseType by remember { mutableStateOf("") }
    var licenseReviewStatus by remember { mutableStateOf("not submitted") }
    var insuranceAgency by remember { mutableStateOf("") }
    var insurancePhone by remember { mutableStateOf("") }
    var insuranceExpiration by remember { mutableStateOf("") }
    var leadEmails by remember { mutableStateOf(true) }
    var professionState by remember { mutableStateOf("") }
    var workRole by remember { mutableStateOf("independent") }
    var professionSearch by remember { mutableStateOf("") }
    var professionCatalog by remember { mutableStateOf(org.json.JSONArray()) }
    var professionRules by remember { mutableStateOf(org.json.JSONArray()) }
    var qualifications by remember { mutableStateOf(org.json.JSONArray()) }
    var selectedProfessionIds by remember { mutableStateOf(setOf<String>()) }
    var savedProfessionIds by remember { mutableStateOf(setOf<String>()) }
    var additionalLicenses by remember { mutableStateOf(org.json.JSONArray()) }
    var changeRequests by remember { mutableStateOf(org.json.JSONArray()) }
    var serviceCatalog by remember { mutableStateOf(org.json.JSONArray()) }
    var selectedServiceIds by remember { mutableStateOf(setOf<String>()) }
    var serviceSearch by remember { mutableStateOf("") }
    var secondLicenseNumber by remember { mutableStateOf("") }
    var secondLicenseState by remember { mutableStateOf("") }
    var secondLicenseType by remember { mutableStateOf("") }
    var extraLicenseState by remember { mutableStateOf("") }
    var extraLicenseNumber by remember { mutableStateOf("") }
    var extraLicenseType by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        io.execute {
            val result = runCatching {
                val bundle = auth.loadContractorProfile()
                bundle.put("change_requests", auth.loadContractorChangeRequests())
                val contractor = bundle.optJSONObject("contractor") ?: org.json.JSONObject()
                val stateCode = contractor.optString("service_state").ifBlank { "WA" }
                val catalog = auth.loadProfessionCatalog()
                val quals = auth.loadContractorQualifications(stateCode)
                val pending = auth.loadPendingProfessionChange()
                    ?.takeIf { it.optString("state_code").uppercase() == stateCode.uppercase() }
                val role = pending?.optString("work_role")?.takeIf { it == "employee" || it == "independent" }
                    ?: (0 until quals.length()).mapNotNull { quals.optJSONObject(it)?.optString("work_role") }.firstOrNull()
                    ?: "independent"
                val rules = auth.loadRoleEligibilityRules(stateCode, role)
                val extraLicenses = auth.loadAdditionalStateLicenses()
                val services = auth.loadServiceCatalog()
                val serviceRows = auth.loadContractorServiceCategoryIds()
                val selectedServices = (0 until serviceRows.length()).mapNotNull { serviceRows.optJSONObject(it)?.optString("category_id")?.takeIf(String::isNotBlank) }.toSet()
                val savedIds = (0 until quals.length()).mapNotNull { quals.optJSONObject(it)?.optString("profession_id")?.takeIf(String::isNotBlank) }.toSet()
                val pendingItems = pending?.optJSONArray("items")
                val selectedIds = if (pendingItems != null) (0 until pendingItems.length()).mapNotNull { pendingItems.optJSONObject(it)?.optString("profession_id")?.takeIf(String::isNotBlank) }.toSet() else savedIds
                Pair(bundle, Triple(Triple(catalog, rules, quals), Triple(extraLicenses, selectedIds, savedIds), Triple(services, selectedServices, role)))
            }
            postToUi {
                loading = false
                result.onSuccess { loaded ->
                    val bundle = loaded.first
                    val p = bundle.optJSONObject("profile") ?: org.json.JSONObject()
                    val c = bundle.optJSONObject("contractor") ?: org.json.JSONObject()
                    val pendingCompany = bundle.optJSONObject("pending_company_changes") ?: org.json.JSONObject()
                    changeRequests = bundle.optJSONArray("change_requests") ?: org.json.JSONArray()
                    fun draftValue(key: String, active: String): String =
                        if (pendingCompany.has(key) && !pendingCompany.isNull(key)) pendingCompany.optString(key) else active
                    professionCatalog = loaded.second.first.first
                    professionRules = loaded.second.first.second
                    qualifications = loaded.second.first.third
                    additionalLicenses = pendingCompany.optJSONArray("additional_state_licenses") ?: loaded.second.second.first
                    serviceCatalog = loaded.second.third.first
                    selectedServiceIds = loaded.second.third.second
                    selectedProfessionIds = loaded.second.second.second
                    savedProfessionIds = loaded.second.second.third
                    professionState = c.optString("service_state").ifBlank { "WA" }
                    workRole = loaded.second.third.third
                    secondLicenseNumber = c.optString("license_number_2")
                    secondLicenseState = c.optString("license_state_2")
                    secondLicenseType = c.optString("license_type_2")
                    fullName = draftValue("full_name", p.optString("full_name"))
                    phone = draftValue("phone", p.optString("phone"))
                    companyName = draftValue("company_name", c.optString("company_name"))
                    companyEmail = draftValue("email", c.optString("email"))
                    address = draftValue("service_address", c.optString("service_address"))
                    city = draftValue("service_city", c.optString("service_city"))
                    state = draftValue("service_state", c.optString("service_state"))
                    zip = draftValue("service_zip_code", c.optString("service_zip_code"))
                    radius = if (pendingCompany.has("service_radius_miles") && !pendingCompany.isNull("service_radius_miles")) pendingCompany.optInt("service_radius_miles", 25).toString() else c.optInt("service_radius_miles", 25).toString()
                    hasLicense = if (pendingCompany.has("has_license") && !pendingCompany.isNull("has_license")) if (pendingCompany.optBoolean("has_license")) "yes" else "no" else if (c.isNull("has_license")) "" else if (c.optBoolean("has_license")) "yes" else "no"
                    licenseNumber = draftValue("license_number", c.optString("license_number"))
                    licenseState = draftValue("license_state", c.optString("license_state"))
                    licenseType = draftValue("license_type", c.optString("license_type"))
                    licenseReviewStatus = c.optString("license_review_status").ifBlank { "not submitted" }
                    insuranceAgency = draftValue("insurance_agency_name", c.optString("insurance_agency_name"))
                    insurancePhone = draftValue("insurance_agent_phone", c.optString("insurance_agent_phone"))
                    insuranceExpiration = draftValue("insurance_expiration_date", c.optString("insurance_expiration_date"))
                    leadEmails = c.optBoolean("lead_email_notifications", true)
                }.onFailure { error = it.message ?: "Could not load contractor profile." }
            }
        }
    }

    if (loading) {
        Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Orange) }
        return
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Surface(color = White, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Company profile", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Contact and business location details are saved directly. License and insurance changes are submitted for administrator review.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 8.dp))
                if (changeRequests.length() > 0) {
                    Divider(color = Line, modifier = Modifier.padding(vertical = 14.dp))
                    Text("Change request history", color = Ink, fontWeight = FontWeight.Bold)
                    for (i in 0 until changeRequests.length()) {
                        val request = changeRequests.optJSONObject(i) ?: continue
                        Text(request.optString("request_type").replace("_", " ") + " · " + request.optString("status").uppercase(), color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                        if (request.optString("admin_note").isNotBlank()) Text("Administrator note: " + request.optString("admin_note"), color = Muted, fontSize = 11.sp)
                        Text(request.optString("created_at"), color = Muted, fontSize = 10.sp)
                    }
                }
                NativeField("Full name", fullName, { fullName = it })
                NativeField("Phone number", phone, { phone = it })
                NativeField("Company name", companyName, { companyName = it })
                NativeField("Company email", companyEmail, { companyEmail = it })
                NativeField("Business street address", address, { address = it })
                NativeField("City", city, { city = it })
                NativeStateSelector("Business address state", state, onSelected = { state = it })
                NativeField("Business ZIP code", zip, { zip = it.filter { ch -> ch.isDigit() }.take(5) })
                OutlinedButton(enabled = zip.matches(Regex("[0-9]{5}")), onClick = {
                    zipStatus = "Looking up ZIP code…"
                    io.execute {
                        val lookup = runCatching { auth.lookupUsZip(zip) }
                        postToUi {
                            lookup.onSuccess { result ->
                                city = result.optString("city")
                                state = result.optString("state")
                                zipStatus = "City and state filled from ZIP. Please verify the address."
                            }.onFailure { zipStatus = it.message ?: "ZIP lookup failed." }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Look up ZIP code") }
                if (zipStatus.isNotBlank()) Text(zipStatus, color = Muted, fontSize = 11.sp)
                NativeRadiusSelector(radius, onSelected = { radius = it })
                var radiusSaving by remember { mutableStateOf(false) }
                OutlinedButton(enabled = !radiusSaving && radius.toIntOrNull() in listOf(10, 25, 50, 100, 150, 250), onClick = {
                    radiusSaving = true
                    io.execute {
                        val saved = runCatching { auth.saveContractorServiceRadius(radius.toInt()) }
                        postToUi { radiusSaving = false; saved.onSuccess { zipStatus = "Service radius saved." }.onFailure { zipStatus = it.message ?: "Could not save radius." } }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text(if (radiusSaving) "Saving radius…" else "Save radius") }
                Text("Only available leads within this distance of your Business ZIP code will be shown. Save the radius separately without resubmitting your company profile.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                Text("Company license review: " + when (licenseReviewStatus) {
                    "verified" -> "Verified"
                    "rejected" -> "Rejected"
                    else -> "Pending review / not verified"
                }, color = if (licenseReviewStatus == "verified") Color(0xFF16734B) else Color(0xFF9A4D16), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                Text("Do you have a current license?", color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(selected = hasLicense == "yes", onClick = { hasLicense = "yes" }, label = { Text("Yes") })
                    FilterChip(selected = hasLicense == "no", onClick = { hasLicense = "no" }, label = { Text("No") })
                }
                if (hasLicense == "yes") {
                    NativeField("License number", licenseNumber, { licenseNumber = it })
                    NativeField("License state", licenseState, { licenseState = it.uppercase().take(2) })
                    NativeField("License type", licenseType, { licenseType = it })
                    Text("Second state license (optional)", color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    NativeField("Second license number", secondLicenseNumber, { secondLicenseNumber = it })
                    NativeField("Second license state", secondLicenseState, { secondLicenseState = it.uppercase().take(2) })
                    NativeField("Second license type", secondLicenseType, { secondLicenseType = it })
                    if (workRole == "independent") {
                        NativeField("Insurance agency", insuranceAgency, { insuranceAgency = it })
                        NativeField("Insurance agent phone", insurancePhone, { insurancePhone = it })
                        NativeField("Insurance expiration date (YYYY-MM-DD)", insuranceExpiration, { insuranceExpiration = it })
                    }
                }
                Divider(color = Line, modifier = Modifier.padding(vertical = 14.dp))
                Text("Work types & license requirements", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Choose the state where you perform the work, select your work status and the professions you offer. Changes are reviewed by ZELPX.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
                NativeField("Profession state (two-letter code)", professionState, { next ->
                    professionState = next.uppercase().take(2)
                    if (professionState.matches(Regex("[A-Z]{2}"))) {
                        saving = true
                        io.execute {
                            val fresh = runCatching {
                                val newQualifications = auth.loadContractorQualifications(professionState)
                                val pending = auth.loadPendingProfessionChange()?.takeIf { it.optString("state_code").uppercase() == professionState }
                                val newRules = auth.loadRoleEligibilityRules(professionState, workRole)
                                Triple(newQualifications, pending, newRules)
                            }
                            postToUi {
                                saving = false
                                fresh.onSuccess { loaded ->
                                    qualifications = loaded.first
                                    professionRules = loaded.third
                                    val pendingItems = loaded.second?.optJSONArray("items")
                                    selectedProfessionIds = if (pendingItems != null) {
                                        (0 until pendingItems.length()).mapNotNull { pendingItems.optJSONObject(it)?.optString("profession_id")?.takeIf(String::isNotBlank) }.toSet()
                                    } else {
                                        (0 until loaded.first.length()).mapNotNull { loaded.first.optJSONObject(it)?.optString("profession_id")?.takeIf(String::isNotBlank) }.toSet()
                                    }
                                }.onFailure { error = it.message ?: "Could not load state rules." }
                            }
                        }
                    }
                })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = workRole == "independent", onClick = {
                        workRole = "independent"
                        io.execute { val fresh = runCatching { auth.loadRoleEligibilityRules(professionState, "independent") }; postToUi { fresh.onSuccess { professionRules = it } } }
                    }, label = { Text("Independent") })
                    FilterChip(selected = workRole == "employee", onClick = {
                        workRole = "employee"
                        io.execute { val fresh = runCatching { auth.loadRoleEligibilityRules(professionState, "employee") }; postToUi { fresh.onSuccess { professionRules = it } } }
                    }, label = { Text("Employee") })
                }
                NativeField("Search professions", professionSearch, { professionSearch = it })
                val visibleProfessions = (0 until professionCatalog.length()).mapNotNull { professionCatalog.optJSONObject(it) }
                    .filter { (it.optString("profession_name") + " " + it.optString("category_name")).contains(professionSearch, true) }
                if (visibleProfessions.isEmpty()) Text("No professions found.", color = Muted, fontSize = 13.sp)
                Surface(color = White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(10.dp)) {
                    visibleProfessions.forEach { profession ->
                        val id = profession.optString("id")
                        val rule = (0 until professionRules.length()).mapNotNull { professionRules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                        val status = when (rule?.optString("requirement_status")) {
                            "not_required" -> "No individual license identified for this limited scope"
                            "required" -> "License / credential required"
                            "conditional" -> "Conditional / employer supervision"
                            "local_only" -> "Local review required"
                            else -> "Not yet verified"
                        }
                        val saved = (0 until qualifications.length()).mapNotNull { qualifications.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Checkbox(checked = id in selectedProfessionIds, onCheckedChange = { checked ->
                                selectedProfessionIds = if (checked) selectedProfessionIds + id else selectedProfessionIds - id
                            })
                            Column(Modifier.weight(1f)) {
                                Text(profession.optString("profession_name"), color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(status + (saved?.optString("verification_status")?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), color = Muted, fontSize = 10.sp)
                                if (rule != null && rule.optString("scope_summary").isNotBlank()) Text(rule.optString("scope_summary"), color = Muted, fontSize = 10.sp)
                            }
                        }
                    }
                    }
                }
                Button(enabled = !saving, onClick = {
                    if (!professionState.matches(Regex("[A-Z]{2}"))) {
                        error = "Enter a valid two-letter state code."
                    } else if (selectedProfessionIds.isEmpty()) {
                        error = "Select at least one profession before saving."
                    } else {
                        saving = true
                        io.execute {
                            val submitted = runCatching {
                                val items = org.json.JSONArray()
                                selectedProfessionIds.forEach { id ->
                                    val rule = (0 until professionRules.length()).mapNotNull { professionRules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                                    val requires = rule?.optString("requirement_status") == "required" || (rule?.optString("requirement_status") == "conditional" && workRole == "independent")
                                    items.put(org.json.JSONObject().put("profession_id", id)
                                        .put("license_required_at_registration", requires)
                                        .put("verification_status", if (requires) "not_submitted" else if (rule?.optString("requirement_status") == "not_required") "not_required" else "pending"))
                                }
                                auth.submitProfessionQualifications(professionState, workRole, items)
                                "Work types submitted for administrator review."
                            }
                            postToUi { saving = false; submitted.onSuccess { status = it; error = "" }.onFailure { error = it.message ?: "Could not submit work types." } }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(if (saving) "Submitting…" else "Submit work types for review") }
                Text("Additional state licenses", color = Ink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
                for (i in 0 until additionalLicenses.length()) {
                    val item = additionalLicenses.optJSONObject(i) ?: continue
                    Text(item.optString("state_code") + " · " + item.optString("license_type") + " · " + item.optString("review_status"), color = Muted, fontSize = 12.sp)
                }
                NativeField("Additional license state", extraLicenseState, { extraLicenseState = it.uppercase().take(2) })
                NativeField("Additional license number", extraLicenseNumber, { extraLicenseNumber = it })
                NativeField("Additional license type", extraLicenseType, { extraLicenseType = it })
                OutlinedButton(enabled = extraLicenseState.matches(Regex("[A-Z]{2}")) && extraLicenseNumber.isNotBlank() && extraLicenseType.isNotBlank() &&
                    (0 until additionalLicenses.length()).none { additionalLicenses.optJSONObject(it)?.optString("state_code") == extraLicenseState },
                    onClick = {
                        val updated = org.json.JSONArray()
                        for (i in 0 until additionalLicenses.length()) updated.put(additionalLicenses.optJSONObject(i))
                        updated.put(org.json.JSONObject().put("state_code", extraLicenseState).put("license_number", extraLicenseNumber.trim()).put("license_type", extraLicenseType.trim()).put("review_status", "pending"))
                        additionalLicenses = updated
                        extraLicenseState = ""; extraLicenseNumber = ""; extraLicenseType = ""
                    }, modifier = Modifier.fillMaxWidth()) { Text("Add another state license") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = leadEmails, onCheckedChange = { leadEmails = it })
                    Text("Email me about new leads", color = Ink, fontSize = 13.sp)
                }
                Button(enabled = !saving, onClick = {
                    val radiusValue = radius.toIntOrNull()
                    if (fullName.isBlank() || phone.isBlank() || companyName.isBlank() || !companyEmail.contains("@") ||
                        address.isBlank() || city.isBlank() || !state.matches(Regex("[A-Z]{2}")) ||
                        !zip.matches(Regex("[0-9]{5}")) || radiusValue == null || radiusValue !in listOf(10, 25, 50, 100, 150, 250) ||
                        hasLicense !in listOf("yes", "no") ||
                        (hasLicense == "yes" && (licenseNumber.isBlank() || !licenseState.matches(Regex("[A-Z]{2}")) || licenseType.isBlank()))) {
                        error = "Complete all required contact, company, address, ZIP and license fields."
                    } else {
                        saving = true
                        error = ""
                        status = "Verifying business address…"
                        io.execute {
                            val result = runCatching {
                                val verified = auth.verifyContractorAddress(address.trim(), city.trim(), state, zip)
                                if (!verified.optBoolean("verified", false)) throw IllegalStateException(verified.optString("error").ifBlank { "Business address verification failed." })
                                val profile = org.json.JSONObject().put("full_name", fullName.trim()).put("phone", phone.trim())
                                val contractor = org.json.JSONObject()
                                    .put("company_name", companyName.trim()).put("email", companyEmail.trim())
                                    .put("service_address", address.trim()).put("service_city", city.trim())
                                    .put("service_state", state).put("service_zip_code", zip)
                                    .put("service_radius_miles", radiusValue)
                                    .put("service_latitude", verified.optDouble("latitude").takeIf { verified.has("latitude") } ?: org.json.JSONObject.NULL)
                                    .put("service_longitude", verified.optDouble("longitude").takeIf { verified.has("longitude") } ?: org.json.JSONObject.NULL)
                                    .put("lead_email_notifications", leadEmails)
                                val compliance = org.json.JSONObject()
                                    .put("has_license", hasLicense == "yes")
                                    .put("license_number", if (hasLicense == "yes") licenseNumber.trim() else org.json.JSONObject.NULL)
                                    .put("license_state", if (hasLicense == "yes") licenseState else org.json.JSONObject.NULL)
                                    .put("license_type", if (hasLicense == "yes") licenseType.trim() else org.json.JSONObject.NULL)
                                    .put("license_number_2", if (hasLicense == "yes" && secondLicenseNumber.isNotBlank()) secondLicenseNumber.trim() else org.json.JSONObject.NULL)
                                    .put("license_state_2", if (hasLicense == "yes" && secondLicenseState.isNotBlank()) secondLicenseState else org.json.JSONObject.NULL)
                                    .put("license_type_2", if (hasLicense == "yes" && secondLicenseType.isNotBlank()) secondLicenseType.trim() else org.json.JSONObject.NULL)
                                    .put("additional_state_licenses", org.json.JSONArray().also { arr ->
                                        for (i in 0 until additionalLicenses.length()) {
                                            val item = additionalLicenses.optJSONObject(i) ?: continue
                                            arr.put(org.json.JSONObject().put("state_code", item.optString("state_code"))
                                                .put("license_number", item.optString("license_number"))
                                                .put("license_type", item.optString("license_type")))
                                        }
                                    })
                                    .put("insurance_agency_name", insuranceAgency.trim().ifBlank { null } ?: org.json.JSONObject.NULL)
                                    .put("insurance_agent_phone", insurancePhone.trim().ifBlank { null } ?: org.json.JSONObject.NULL)
                                    .put("insurance_expiration_date", insuranceExpiration.ifBlank { null } ?: org.json.JSONObject.NULL)
                                auth.saveContractorProfile(profile, contractor, compliance)
                                auth.saveContractorServiceCategoryIds(selectedServiceIds)
                                "Saved. Service selections are active; license and insurance changes are pending administrator review."
                            }
                            postToUi {
                                saving = false
                                result.onSuccess { status = it; onSaved(it) }
                                    .onFailure { error = it.message ?: "Could not save company profile."; status = "" }
                            }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text(if (saving) "Saving…" else "Save company details")
                }
                if (status.isNotBlank()) Text(status, color = Color(0xFF16734B), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                if (error.isNotBlank()) Text(error, color = Color(0xFFB42318), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}


@Composable
private fun NativeContractorRegistration(
    email: String,
    password: String,
    auth: NativeAuthRepository,
    io: java.util.concurrent.ExecutorService,
    postToUi: ((() -> Unit) -> Unit),
    busy: Boolean,
    message: String,
    success: Boolean,
    onEmail: (String) -> Unit,
    onPassword: (String) -> Unit,
    onBack: () -> Unit,
    onSubmit: (org.json.JSONObject) -> Unit
) {
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var company by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var state by remember { mutableStateOf("WA") }
    var zip by remember { mutableStateOf("") }
    var zipStatus by remember { mutableStateOf("") }
    var serviceLatitude by remember { mutableStateOf<Double?>(null) }
    var serviceLongitude by remember { mutableStateOf<Double?>(null) }
    var radius by remember { mutableStateOf("25") }
    var hasLicense by remember { mutableStateOf("") }
    var licenseNumber by remember { mutableStateOf("") }
    var licenseState by remember { mutableStateOf("WA") }
    var licenseType by remember { mutableStateOf("") }
    var licenseNumber2 by remember { mutableStateOf("") }
    var licenseState2 by remember { mutableStateOf("") }
    var licenseType2 by remember { mutableStateOf("") }
    var workRole by remember { mutableStateOf("independent") }
    var insuranceAgency by remember { mutableStateOf("") }
    var insurancePhone by remember { mutableStateOf("") }
    var insuranceExpiration by remember { mutableStateOf("") }
    var professionSearch by remember { mutableStateOf("") }
    var serviceCatalog by remember { mutableStateOf(org.json.JSONArray()) }
    var professionCatalog by remember { mutableStateOf(org.json.JSONArray()) }
    var categoryMap by remember { mutableStateOf(org.json.JSONArray()) }
    var rules by remember { mutableStateOf(org.json.JSONArray()) }
    var selectedCategories by remember { mutableStateOf(setOf<String>()) }
    var selectedProfessions by remember { mutableStateOf(setOf<String>()) }
    var agree by remember { mutableStateOf(false) }
    var conditionalAck by remember { mutableStateOf(false) }
    var unverifiedAck by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        io.execute {
            val result = runCatching {
                val services = auth.loadServiceCatalog()
                val professions = auth.loadProfessionCatalog()
                val mapping = auth.loadServiceCategoryProfessionMap()
                val initialRules = auth.loadRoleEligibilityRules(state, workRole)
                listOf(services, professions, mapping, initialRules)
            }
            postToUi {
                loading = false
                result.onSuccess { serviceCatalog = it[0]; professionCatalog = it[1]; categoryMap = it[2]; rules = it[3] }
                    .onFailure { loadError = it.message ?: "Could not load contractor registration catalog." }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Paper).verticalScroll(rememberScrollState()).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink) }
            Text("ZELPX · CONTRACTOR APPLICATION", color = Orange, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text("Create your contractor account", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
        Surface(color = White, shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                NativeField("Full name", fullName, { fullName = it })
                NativeField("Phone number", phone, { phone = it })
                NativeField("Company name", company, { company = it })
                NativeField("Company email", email, onEmail)
                NativeField("Password (8 characters minimum)", password, onPassword, true)
                Divider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                Text("Business location", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                NativeField("Street address", address, { address = it })
                NativeField("City", city, { city = it })
                NativeField("State abbreviation", state, { state = it.uppercase().take(2) })
                NativeField("5-digit ZIP code", zip, { zip = it.filter(Char::isDigit).take(5) })
                OutlinedButton(enabled = zip.matches(Regex("[0-9]{5}")), onClick = {
                    zipStatus = "Looking up ZIP code…"
                    io.execute {
                        val lookup = runCatching { auth.lookupUsZip(zip) }
                        postToUi {
                            lookup.onSuccess { result ->
                                city = result.optString("city")
                                state = result.optString("state")
                                serviceLatitude = result.optDouble("latitude").takeIf { result.has("latitude") && !result.isNull("latitude") }
                                serviceLongitude = result.optDouble("longitude").takeIf { result.has("longitude") && !result.isNull("longitude") }
                                zipStatus = "City and state filled from ZIP. Please verify the address."
                            }.onFailure { zipStatus = it.message ?: "ZIP lookup failed." }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Look up ZIP code") }
                if (zipStatus.isNotBlank()) Text(zipStatus, color = Muted, fontSize = 11.sp)
                NativeField("Service radius (10, 25, 50, 100, 150, 250 miles)", radius, { radius = it })
                Divider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                Text("License and insurance", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = hasLicense == "yes", onClick = { hasLicense = "yes" }, label = { Text("I have a license") })
                    FilterChip(selected = hasLicense == "no", onClick = { hasLicense = "no" }, label = { Text("No license") })
                }
                if (hasLicense == "yes") {
                    NativeField("License number", licenseNumber, { licenseNumber = it })
                    NativeField("License issuing state", licenseState, { licenseState = it.uppercase().take(2) })
                    NativeField("License type", licenseType, { licenseType = it })
                    Text("Second state license (optional)", color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    NativeField("Second license number", licenseNumber2, { licenseNumber2 = it })
                    NativeField("Second license state", licenseState2, { licenseState2 = it.uppercase().take(2) })
                    NativeField("Second license type", licenseType2, { licenseType2 = it })
                    if (workRole == "independent") {
                        NativeField("Insurance agency", insuranceAgency, { insuranceAgency = it })
                        NativeField("Insurance agent phone", insurancePhone, { insurancePhone = it })
                        NativeField("Insurance expiration date (YYYY-MM-DD)", insuranceExpiration, { insuranceExpiration = it })
                    }
                }
                Divider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                Text("Work types and state requirements", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Select the state where you will perform work. Review the licensing rules before submitting.", color = Muted, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NativeField("Work state", state, { state = it.uppercase().take(2) })
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = state.matches(Regex("[A-Z]{2}")) && !loading, onClick = {
                        loading = true
                        io.execute {
                            val result = runCatching { auth.loadRoleEligibilityRules(state, workRole) }
                            postToUi { loading = false; result.onSuccess { rules = it }.onFailure { loadError = it.message ?: "Could not load state rules." } }
                        }
                    }) { Text("Load rules") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = workRole == "independent", onClick = {
                        workRole = "independent"
                        io.execute { val result = runCatching { auth.loadRoleEligibilityRules(state, "independent") }; postToUi { result.onSuccess { rules = it } } }
                    }, label = { Text("Independent") })
                    FilterChip(selected = workRole == "employee", onClick = {
                        workRole = "employee"
                        io.execute { val result = runCatching { auth.loadRoleEligibilityRules(state, "employee") }; postToUi { result.onSuccess { rules = it } } }
                    }, label = { Text("Employee") })
                }
                Text("Select service categories", color = Ink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                if (loading) CircularProgressIndicator(color = Orange, modifier = Modifier.size(24.dp))
                val visibleServiceCategories = (0 until serviceCatalog.length()).mapNotNull { serviceCatalog.optJSONObject(it) }
                    .filter { category ->
                        val mapping = (0 until categoryMap.length()).mapNotNull { categoryMap.optJSONObject(it) }
                            .firstOrNull { it.optString("category_id") == category.optString("id") && it.optString("mapping_status") == "mapped" }
                        val rule = mapping?.let { map ->
                            (0 until rules.length()).mapNotNull { rules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == map.optString("profession_id") }
                        }
                        val requirement = rule?.optString("requirement_status") ?: "unverified"
                        (hasLicense == "yes" && requirement in listOf("required", "conditional")) ||
                            (hasLicense == "no" && requirement == "not_required") || hasLicense.isBlank()
                    }
                visibleServiceCategories.forEach { item ->
                    val id = item.optString("id")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id in selectedCategories, onCheckedChange = { checked ->
                            selectedCategories = if (checked) selectedCategories + id else selectedCategories - id
                        })
                        Text(item.optString("name"), color = Ink, fontSize = 13.sp)
                    }
                }
                Text("Select professions", color = Ink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                NativeField("Search professions", professionSearch, { professionSearch = it })
                val visible = (0 until professionCatalog.length()).mapNotNull { professionCatalog.optJSONObject(it) }
                    .filter { profession ->
                        val rule = (0 until rules.length()).mapNotNull { rules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == profession.optString("id") }
                        val requirement = rule?.optString("requirement_status") ?: "unverified"
                        val licenseMatch = when (hasLicense) {
                            "yes" -> requirement in listOf("required", "conditional")
                            "no" -> requirement == "not_required"
                            else -> true
                        }
                        licenseMatch && (profession.optString("profession_name") + " " + profession.optString("category_name")).contains(professionSearch, true)
                    }
                visible.forEach { profession ->
                    val id = profession.optString("id")
                    val rule = (0 until rules.length()).mapNotNull { rules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                    val label = when (rule?.optString("requirement_status")) {
                        "not_required" -> "No individual license identified for this limited scope"
                        "required" -> "License / credential required"
                        "conditional" -> "Conditional / employer supervision"
                        "local_only" -> "Local review required"
                        else -> "Not yet verified"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id in selectedProfessions, onCheckedChange = { checked ->
                            selectedProfessions = if (checked) selectedProfessions + id else selectedProfessions - id
                        })
                        Column {
                            Text(profession.optString("profession_name"), color = Ink, fontSize = 13.sp)
                            Text(label, color = Muted, fontSize = 10.sp)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = conditionalAck, onCheckedChange = { conditionalAck = it })
                    Text("I will obtain required licenses, registrations, permits or employer supervision before accepting work.", color = Muted, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = unverifiedAck, onCheckedChange = { unverifiedAck = it })
                    Text("I will verify unreviewed state, local and task-specific requirements before performing work.", color = Muted, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = agree, onCheckedChange = { agree = it })
                    Text("I have reviewed and accept the ZELPX work and licensing information.", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (loadError.isNotBlank()) Text(loadError, color = Color(0xFFB42318), fontSize = 12.sp)
                if (localError.isNotBlank()) Text(localError, color = Color(0xFFB42318), fontSize = 12.sp)
                if (message.isNotBlank()) Text(message, color = if (success) Color(0xFF16734B) else Color(0xFFB42318), fontSize = 12.sp)
                Button(enabled = !busy && !loading, onClick = {
                    val radiusValue = radius.toIntOrNull()
                    val selectedRules = selectedProfessions.mapNotNull { id ->
                        (0 until rules.length()).mapNotNull { rules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                    }
                    val explicitlyRequiredWithoutLicense = selectedRules.filter { rule ->
                        val eligibility = rule.optString("eligibility_status")
                        eligibility == "individual_trade_credential_required" ||
                            (workRole == "independent" && eligibility in listOf("contractor_license_or_registration_required", "employer_license_and_supervision", "conditional"))
                    }
                    val needsPersonalCredential = selectedRules.any { it.optString("eligibility_status") == "individual_trade_credential_required" } ||
                        (workRole == "independent" && selectedRules.any { it.optString("requirement_status") == "required" || it.optString("requirement_status") == "conditional" })
                    val hasUnverified = selectedRules.any { it.optString("requirement_status") in listOf("unverified", "local_only") } ||
                        selectedCategories.any { categoryId ->
                            (0 until categoryMap.length()).mapNotNull { categoryMap.optJSONObject(it) }
                                .none { it.optString("category_id") == categoryId && it.optString("mapping_status") == "mapped" && it.optString("profession_id").isNotBlank() }
                        }
                    val expired = runCatching {
                        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                        formatter.isLenient = false
                        val expiry = formatter.parse(insuranceExpiration)
                        expiry != null && expiry.before(java.util.Date())
                    }.getOrDefault(false)
                    localError = when {
                        email.isBlank() || !email.contains("@") || password.length < 8 -> "Enter a valid email and a password with at least 8 characters."
                        fullName.isBlank() || phone.isBlank() || company.isBlank() || address.isBlank() || city.isBlank() || !state.matches(Regex("[A-Z]{2}")) || !zip.matches(Regex("[0-9]{5}")) -> "Complete your name, phone, company and valid business address."
                        radiusValue == null || radiusValue !in listOf(10, 25, 50, 100, 150, 250) -> "Choose a valid service radius."
                        hasLicense !in listOf("yes", "no") -> "Select whether you have a current license."
                        selectedCategories.isEmpty() -> "Select at least one service category."
                        explicitlyRequiredWithoutLicense.isNotEmpty() && hasLicense != "yes" -> "A current license or individual trade credential is required for one or more selected professions."
                        needsPersonalCredential && (hasLicense != "yes" || licenseNumber.isBlank() || !licenseState.matches(Regex("[A-Z]{2}")) || licenseType.isBlank()) -> "Enter your license number, issuing state and type for the selected work."
                        hasLicense == "yes" && (licenseNumber2.isNotBlank() || licenseState2.isNotBlank() || licenseType2.isNotBlank()) && (licenseNumber2.isBlank() || !licenseState2.matches(Regex("[A-Z]{2}")) || licenseType2.isBlank()) -> "Complete all three fields for the second state license, or leave all three blank."
                        hasLicense == "yes" && licenseState2.isNotBlank() && licenseState2 == licenseState -> "Choose two different states for your licenses."
                        selectedRules.any { it.optString("requirement_status") == "conditional" } && !conditionalAck -> "Confirm the conditional licensing and supervision requirements."
                        hasUnverified && !unverifiedAck -> "Confirm that you will verify unreviewed state and local requirements."
                        workRole == "independent" && hasLicense == "yes" && (insuranceAgency.isBlank() || insurancePhone.isBlank() || insuranceExpiration.isBlank()) -> "Licensed independent contractors must provide current insurance agency, agent phone and expiration date."
                        workRole == "independent" && hasLicense == "yes" && expired -> "Your insurance policy has expired. Enter a current expiration date."
                        !agree -> "Accept the work and licensing information before creating your account."
                        else -> ""
                    }
                    if (localError.isBlank()) {
                        val metadata = org.json.JSONObject()
                            .put("full_name", fullName.trim()).put("phone", phone.trim())
                            .put("company_name", company.trim()).put("service_address", address.trim())
                            .put("service_city", city.trim()).put("service_state", state)
                            .put("service_zip_code", zip).put("service_radius_miles", radiusValue)
                            .put("service_latitude", serviceLatitude ?: org.json.JSONObject.NULL)
                            .put("service_longitude", serviceLongitude ?: org.json.JSONObject.NULL)
                            .put("has_license", hasLicense == "yes")
                            .put("license_number", if (hasLicense == "yes") licenseNumber.trim() else org.json.JSONObject.NULL)
                            .put("license_state", if (hasLicense == "yes") licenseState else org.json.JSONObject.NULL)
                            .put("license_type", if (hasLicense == "yes") licenseType.trim() else org.json.JSONObject.NULL)
                            .put("license_number_2", if (hasLicense == "yes" && licenseNumber2.isNotBlank()) licenseNumber2.trim() else org.json.JSONObject.NULL)
                            .put("license_state_2", if (hasLicense == "yes" && licenseState2.isNotBlank()) licenseState2 else org.json.JSONObject.NULL)
                            .put("license_type_2", if (hasLicense == "yes" && licenseType2.isNotBlank()) licenseType2.trim() else org.json.JSONObject.NULL)
                            .put("insurance_agency_name", if (workRole == "independent") insuranceAgency.trim() else org.json.JSONObject.NULL)
                            .put("insurance_agent_phone", if (workRole == "independent") insurancePhone.trim() else org.json.JSONObject.NULL)
                            .put("insurance_expiration_date", if (workRole == "independent") insuranceExpiration else org.json.JSONObject.NULL)
                            .put("zelpx_signup_profession_ids", org.json.JSONArray().also { arr -> selectedProfessions.forEach { arr.put(it) } })
                            .put("zelpx_signup_service_category_ids", org.json.JSONArray().also { arr -> selectedCategories.forEach { arr.put(it) } })
                            .put("zelpx_signup_work_role", workRole)
                        onSubmit(metadata)
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(50.dp)) {
                    Text(if (busy) "Creating account…" else "Submit contractor application")
                }
            }
        }
    }
}
