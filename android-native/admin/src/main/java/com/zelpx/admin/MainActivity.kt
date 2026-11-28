package com.zelpx.admin

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val SUPABASE_URL = "https://zsrnjkndgbchfxibxiyd.supabase.co"
private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"
private const val PREFS = "zelpx_admin_secure_session"
private const val KEY_ALIAS = "zelpx_admin_refresh_token_key"
private val ZelpxOrange = Color(0xFFF07828)
private val Ink = Color(0xFF202124)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createAdminNotificationChannel()
        setContent { AdminLoginScreen() }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4101)
        }
    }
}

@Composable
private fun AdminLoginScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var rememberDevice by remember { mutableStateOf(false) }
    var autoLoginChecked by remember { mutableStateOf(false) }
    var accessToken by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        rememberDevice = prefs.getBoolean("remember_device", false)
        if (rememberDevice) {
            val refreshToken = runCatching { readSecureToken(context) }.getOrNull()
            if (!refreshToken.isNullOrBlank()) {
                busy = true
                message = "Restoring your secure session…"
                try {
                    val session = withContext(Dispatchers.IO) { refreshSupabaseSession(refreshToken) }
                    val role = withContext(Dispatchers.IO) { verifyAdminRole(session.userId, session.accessToken) }
                    if (role == "admin") {
                        writeSecureToken(context, session.refreshToken)
                        accessToken = session.accessToken
                        registerZelpxFcmToken(context, session.accessToken)
                        signedIn = true
                        message = "Secure session restored."
                    } else {
                        clearSavedSession(context)
                        rememberDevice = false
                        message = "Saved session cleared. Please sign in again."
                    }
                } catch (_: Exception) {
                    clearSavedSession(context)
                    rememberDevice = false
                    message = "Please sign in again to continue."
                } finally {
                    busy = false
                }
            }
        }
        autoLoginChecked = true
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = ZelpxOrange, onPrimary = Color.White)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFFFFBF7)) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start
            ) {
                Text("ZELPX", color = ZelpxOrange, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(if (signedIn) "Admin access verified" else "Administrator sign in", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(if (signedIn) "Your account has administrator access." else "Sign in with your existing ZELPX administrator account.", color = Color(0xFF626262))
                if (!signedIn) {
                    Spacer(Modifier.height(28.dp))
                    OutlinedTextField(
                        value = email, onValueChange = { email = it },
                        label = { Text("Email") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("Password") }, singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (passwordVisible) "Hide password" else "Show password",
                                    tint = ZelpxOrange
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberDevice,
                            onCheckedChange = { rememberDevice = it },
                            colors = CheckboxDefaults.colors(checkedColor = ZelpxOrange)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Remember me on this device", fontWeight = FontWeight.Medium, color = Ink)
                            Text("Sign in automatically next time", fontSize = 12.sp, color = Color(0xFF666666))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            if (email.isBlank() || password.isBlank()) {
                                message = "Enter your email and password."
                            } else {
                                scope.launch {
                                    busy = true
                                    message = ""
                                    try {
                                        val session = withContext(Dispatchers.IO) {
                                            signInWithSupabase(email.trim(), password)
                                        }
                                        val role = withContext(Dispatchers.IO) {
                                            verifyAdminRole(session.userId, session.accessToken)
                                        }
                                        if (role != "admin") error("This account does not have administrator access.")
                                        accessToken = session.accessToken
                                        if (rememberDevice) {
                                            writeSecureToken(context, session.refreshToken)
                                            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                                                .edit().putBoolean("remember_device", true).apply()
                                        } else {
                                            clearSavedSession(context)
                                        }
                                        registerZelpxFcmToken(context, session.accessToken)
                        signedIn = true
                                        password = ""
                                        message = "Administrator access verified."
                                    } catch (e: Exception) {
                                        message = e.message ?: "Unable to sign in. Please try again."
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = !busy && autoLoginChecked,
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text("Sign in", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    AdminDashboard(
                        accessToken = accessToken,
                        onSignOut = {
                            clearSavedSession(context)
                            accessToken = null
                            signedIn = false
                            rememberDevice = false
                            message = "You have been signed out."
                        }
                    )
                }
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text(message, color = if (signedIn) Color(0xFF247A43) else Color(0xFFB3261E))
                }
            }
        }
    }
}

private const val ADMIN_ALERT_CHANNEL = "zelpx_admin_alerts"

private fun ComponentActivity.createAdminNotificationChannel(forceUpdate: Boolean = false) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val prefs = getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val soundEnabled = prefs.getBoolean("alerts_sound", true)
        val vibrationEnabled = prefs.getBoolean("alerts_vibration", true)
        val manager = getSystemService(NotificationManager::class.java)
        if (forceUpdate) manager.deleteNotificationChannel(ADMIN_ALERT_CHANNEL)
        val channel = NotificationChannel(
            ADMIN_ALERT_CHANNEL,
            "ZELPX Admin Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Important marketplace, lead, sales, registration and verification alerts"
            enableVibration(vibrationEnabled)
            if (soundEnabled) {
                setSound(
                    android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            } else {
                setSound(null, null)
            }
        }
        manager.createNotificationChannel(channel)
    }
}

private data class SupabaseSession(val userId: String, val accessToken: String, val refreshToken: String)

private fun signInWithSupabase(email: String, password: String): SupabaseSession =
    supabaseAuthRequest("token?grant_type=password", JSONObject().put("email", email).put("password", password))

private fun refreshSupabaseSession(refreshToken: String): SupabaseSession =
    supabaseAuthRequest("token?grant_type=refresh_token", JSONObject().put("refresh_token", refreshToken))

private fun supabaseAuthRequest(path: String, payload: JSONObject): SupabaseSession {
    val connection = URL("$SUPABASE_URL/auth/v1/$path").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.doOutput = true
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        if (status !in 200..299) {
            error(json.optString("msg", json.optString("message", "Authentication failed. Please check your credentials.")))
        }
        return SupabaseSession(
            userId = json.getJSONObject("user").getString("id"),
            accessToken = json.getString("access_token"),
            refreshToken = json.getString("refresh_token")
        )
    } finally {
        connection.disconnect()
    }
}

private fun verifyAdminRole(userId: String, accessToken: String): String {
    val connection = URL("$SUPABASE_URL/rest/v1/profiles?select=role&id=eq.$userId").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Accept", "application/json")
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error("Could not verify administrator permissions (HTTP $status).")
        val rows = JSONArray(body)
        if (rows.length() == 0) return ""
        return rows.getJSONObject(0).optString("role")
    } finally {
        connection.disconnect()
    }
}

private fun getOrCreateSessionKey(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(
        KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
    )
    return generator.generateKey()
}

private fun writeSecureToken(context: android.content.Context, token: String) {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSessionKey())
    val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
        .putString("refresh_token_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        .putString("refresh_token_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        .putBoolean("remember_device", true)
        .apply()
}

private fun readSecureToken(context: android.content.Context): String? {
    val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    val ciphertext = prefs.getString("refresh_token_ciphertext", null) ?: return null
    val iv = prefs.getString("refresh_token_iv", null) ?: return null
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        Cipher.DECRYPT_MODE,
        getOrCreateSessionKey(),
        GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
    )
    return String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
}

private fun clearSavedSession(context: android.content.Context) {
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().clear().apply()
}


private data class AdminMetrics(
    val customers: Int = 0,
    val contractors: Int = 0,
    val verifiedContractors: Int = 0,
    val pendingApprovals: Int = 0,
    val pendingCustomerRequests: Int = 0,
    val leads: Int = 0,
    val purchases: Int = 0,
    val revenueCents: Long = 0L
)

@Composable
private fun AdminDashboard(accessToken: String?, onSignOut: () -> Unit) {
    var metrics by remember { mutableStateOf<AdminMetrics?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var selectedSection by remember { mutableStateOf<String?>(null) }
    var selectedRecord by remember { mutableStateOf<AdminRecord?>(null) }
    var unreadCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val seenPrefs = remember { context.getSharedPreferences("zelpx_admin_seen_sections", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        val token = accessToken ?: return
        scope.launch {
            loading = true
            errorText = ""
            try {
                metrics = withContext(Dispatchers.IO) { loadAdminMetrics(token) }
                unreadCounts = withContext(Dispatchers.IO) { loadUnreadSectionCounts(token, seenPrefs) }
            } catch (e: Exception) {
                errorText = e.message ?: "Unable to load dashboard data."
            } finally {
                loading = false
            }
        }
    }

    val goBack: () -> Unit = {
        if (selectedRecord != null) selectedRecord = null
        else if (selectedSection != null) selectedSection = null
    }
    BackHandler(enabled = selectedRecord != null || selectedSection != null) { goBack() }
    LaunchedEffect(accessToken) { refresh() }

    if (selectedSection != null) {
        if (selectedRecord != null) {
            AdminRecordScreen(record = selectedRecord!!, accessToken = accessToken, onBack = { selectedRecord = null }, onActionComplete = { selectedRecord = null; selectedSection = null; refresh() })
        } else {
            if (selectedSection == "Notification Settings") {
                NotificationSettingsScreen(onBack = { selectedSection = null })
            } else {
                LaunchedEffect(selectedSection) { selectedSection?.let { seenPrefs.edit().putLong("seen_$it", System.currentTimeMillis()).apply(); unreadCounts = unreadCounts + (it to 0) } }
                AdminSectionScreen(
                    title = selectedSection!!,
                    accessToken = accessToken,
                    onBack = { selectedSection = null },
                    onOpenRecord = { selectedRecord = it }
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Admin Dashboard", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text("Marketplace overview", color = Color(0xFF666666), fontSize = 14.sp)
            }
            TextButton(onClick = { selectedSection = "Notification Settings" }) { Text("Notifications", color = ZelpxOrange, fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = { refresh() }, enabled = !loading) { Text("Refresh", color = ZelpxOrange) }
        }
        if (loading && metrics == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ZelpxOrange)
            Text("Loading live marketplace data…", color = Color(0xFF666666))
        }
        metrics?.let { m ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("Customers", m.customers.toString(), Modifier.weight(1f))
                MetricCard("Contractors", m.contractors.toString(), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("Verified contractors", m.verifiedContractors.toString(), Modifier.weight(1f))
                MetricCard("Total leads", m.leads.toString(), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("New customer requests", m.pendingCustomerRequests.toString(), Modifier.weight(1f))
                MetricCard("Pending contractor reviews", m.pendingApprovals.toString(), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("Lead purchases", m.purchases.toString(), Modifier.weight(1f))
                MetricCard("Total leads", m.leads.toString(), Modifier.weight(1f))
            }
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(18.dp)) {
                    Text("Lead sales revenue", color = Color(0xFF666666), fontSize = 13.sp)
                    Text("$" + "%.2f".format(m.revenueCents / 100.0), fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Text("Based on recorded lead purchases", color = Color(0xFF777777), fontSize = 12.sp)
                }
            }
        }
        if (errorText.isNotBlank()) {
            Text(errorText, color = Color(0xFFB3261E), fontSize = 13.sp)
            TextButton(onClick = { refresh() }) { Text("Try again", color = ZelpxOrange) }
        }
        Text("Management", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
        val sections = listOf(
            "Contractors" to "Review and manage contractor accounts",
            "Find Contractors" to "Search all contractor accounts by name, business, email or phone",
            "New Contractor Registrations" to "Review new registrations and approve with license, without license, or decline",
            "Unlicensed Contractors" to "Find contractor accounts without a current verified license",
            "Customers" to "View and manage customer accounts",
            "New Leads" to "Review and manage service requests",
            "Verified Leads" to "View published leads posted for sale",
            "Refund Requests" to "Review contractor refund requests and purchased lead details",
            "Lead Pricing" to "View service categories and pricing setup",
            "Contractor Activity" to "Review contractor profile change requests",
            "Payments & Revenue" to "Review recorded lead purchases",
            "Fraud Protection" to "Review lead protection claims",
            "Maintenance Mode" to "View site maintenance settings",
            "Notification Settings" to "Control sound, vibration and background alert preferences"
        )
        sections.forEach { (title, subtitle) ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { selectedSection = title },
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text(subtitle, fontSize = 12.sp, color = Color(0xFF666666))
                    }
                    val unread = unreadCounts[title] ?: 0
                    if (unread > 0) {
                        Surface(color = ZelpxOrange, shape = androidx.compose.foundation.shape.CircleShape) {
                            Text(if (unread > 99) "99+" else unread.toString(), color = Color.White, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("›", color = ZelpxOrange, fontSize = 25.sp)
                }
            }
        }
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
    }
}

private fun loadUnreadSectionCounts(accessToken: String, prefs: android.content.SharedPreferences): Map<String, Int> {
    val now = System.currentTimeMillis()
    val sections = listOf(
        Triple("Contractors", "contractors", "created_at"),
        Triple("Customers", "profiles", "created_at"),
        Triple("New Leads", "service_requests", "created_at"),
        Triple("Lead Pricing", "service_categories", "created_at"),
        Triple("Contractor Activity", "contractor_change_requests", "created_at"),
        Triple("Payments & Revenue", "lead_purchases", "purchased_at"),
        Triple("Fraud Protection", "lead_protection_claims", "created_at"),
        Triple("Maintenance Mode", "site_settings", "updated_at")
    )
    val result = LinkedHashMap<String, Int>()
    sections.forEach { (section, table, timeColumn) ->
        val seen = prefs.getLong("seen_$section", 0L)
        val since = if (seen == 0L) now - 86400000L else seen
        val iso = java.time.Instant.ofEpochMilli(since).toString()
        val filter = buildString {
            append(timeColumn + "=gt." + java.net.URLEncoder.encode(iso, "UTF-8"))
            when (section) {
                "New Leads" -> append("&status=eq.new&lead_id=is.null")
                "Contractor Activity", "Fraud Protection" -> append("&status=eq.pending")
            }
        }
        result[section] = runCatching { fetchSupabaseCount(table, filter, accessToken) }.getOrDefault(0)
    }
    return result
}

private data class AdminRecord(
    val id: String,
    val title: String,
    val subtitle: String,
    val details: String,
    val rawDetails: String,
    val fullDetails: String = "",
    val section: String = ""
)

@Composable
private fun AdminSectionScreen(
    title: String,
    accessToken: String?,
    onBack: () -> Unit,
    onOpenRecord: (AdminRecord) -> Unit
) {
    var records by remember { mutableStateOf<List<AdminRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("all") }
    var refreshVersion by remember { mutableIntStateOf(0) }

    BackHandler(onBack = onBack)
    LaunchedEffect(title, accessToken, refreshVersion) {
        val token = accessToken
        if (token == null) {
            errorText = "Your session has expired. Please sign in again."
            loading = false
        } else {
            loading = true
            errorText = ""
            try {
                records = withContext(Dispatchers.IO) { loadAdminSection(title, token) }
            } catch (e: Exception) {
                errorText = e.message ?: "Unable to load this section."
            } finally {
                loading = false
            }
        }
    }

    val filteredRecords = remember(records, searchText, statusFilter) {
        records.filter { record ->
            val matchesSearch = searchText.isBlank() || listOf(record.title, record.subtitle, record.details, record.rawDetails)
                .any { value -> value.contains(searchText, ignoreCase = true) }
            val status = runCatching { JSONObject(record.rawDetails).optString("status", "new") }.getOrDefault("new")
            val matchesStatus = when (statusFilter) { "new" -> status == "new"; "other" -> status != "new"; else -> true }
            matchesSearch && matchesStatus
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back", color = ZelpxOrange) }
            Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
            TextButton(onClick = { refreshVersion++ }, enabled = !loading) { Text("Refresh", color = ZelpxOrange) }
        }
        val statuses = remember(records) {
            fun countStatus(vararg words: String): Int = records.count { record ->
                val line = (record.title + " " + record.subtitle + " " + record.details).lowercase()
                words.any { word -> Regex("(^|[^a-z])" + Regex.escape(word) + "([^a-z]|$)").containsMatchIn(line) }
            }
            listOf("Total " + records.size, "Pending " + countStatus("pending"),
                "Approved " + countStatus("approved"), "Verified " + countStatus("verified"),
                "Rejected " + countStatus("rejected", "declined"), "Sold " + countStatus("sold", "purchased"))
        }
        if (title == "New Leads") {
            Text("New customer service requests arrive here first. Review the customer details, automatic verification and job information, verify the ZIP code, set the lead price, and publish only after your approval.",
                color = Color(0xFF666666), fontSize = 13.sp, lineHeight = 18.sp)
            OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Search customer / request") },
                placeholder = { Text("Name, phone, address, service, request ID") })
            Text("Filter by status", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF666666))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "All new leads", "new" to "New", "other" to "Other statuses").forEach { (value, label) ->
                    FilterChip(selected = statusFilter == value, onClick = { statusFilter = value }, label = { Text(label) })
                }
            }
            OutlinedButton(onClick = { refreshVersion++ }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Refresh new leads") }
            Text("${filteredRecords.size} of ${records.size} new leads", color = Color(0xFF666666), fontSize = 13.sp)
        } else {
            Text(statuses.joinToString("  •  "), color = Color(0xFF666666), fontSize = 12.sp)
            OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Search " + title) },
                trailingIcon = { if (searchText.isNotEmpty()) TextButton(onClick = { searchText = "" }) { Text("Clear") } })
        }
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ZelpxOrange)
            Text("Loading…", color = Color(0xFF666666))
        }
        if (errorText.isNotBlank()) {
            Text(errorText, color = Color(0xFFB3261E))
            Text("Check your connection and administrator database permissions.", color = Color(0xFF666666), fontSize = 12.sp)
        }
        if (!loading && errorText.isBlank() && filteredRecords.isEmpty()) {
            Text(if (records.isEmpty()) "No records found." else "No matching records.", color = Color(0xFF666666))
        }
        filteredRecords.forEach { record ->
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(record.title, fontWeight = FontWeight.Bold, color = Ink, fontSize = 16.sp)
                    Text(record.subtitle, color = Color(0xFF666666), fontSize = 12.sp)
                    if (title == "New Leads") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(color = Color(0xFFFFF1E8), shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) {
                                Text("🔔 Review", color = Color(0xFFB9471D), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = { onOpenRecord(record) }) { Text("Open") }
                        }
                        Text("⚠ Review required", color = Color(0xFF263746), fontSize = 13.sp)
                    } else {
                        if (record.details.isNotBlank()) Text(record.details, color = Color(0xFF666666), fontSize = 12.sp,
                            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        TextButton(onClick = { onOpenRecord(record) }) { Text("Open ›", color = ZelpxOrange) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminRecordScreen(record: AdminRecord, accessToken: String?, onBack: () -> Unit, onActionComplete: () -> Unit) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    var priceText by remember { mutableStateOf("") }
    var actionBusy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf("") }
    var adminReviewConfirmed by remember(record.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var blockReason by remember { mutableStateOf("") }
    var serviceCategory by remember(record.id) { mutableStateOf("") }
    var categoryOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var categoryMenuExpanded by remember { mutableStateOf(false) }
    var urgencyMenuExpanded by remember { mutableStateOf(false) }
    var zipCode by remember(record.id) { mutableStateOf("") }
    var city by remember(record.id) { mutableStateOf("") }
    var state by remember(record.id) { mutableStateOf("") }
    var latitude by remember(record.id) { mutableStateOf<Double?>(null) }
    var longitude by remember(record.id) { mutableStateOf<Double?>(null) }
    var urgency by remember(record.id) { mutableStateOf("Normal") }
    var zipStatus by remember { mutableStateOf("") }
    var zipBusy by remember { mutableStateOf(false) }
    val requestJson = remember(record.rawDetails) { runCatching { JSONObject(record.rawDetails) }.getOrDefault(JSONObject()) }
    LaunchedEffect(record.id, accessToken) {
        if (requestJson.has("service_type")) {
            serviceCategory = requestJson.optString("service_type")
            zipCode = requestJson.optString("service_zip_code")
            city = requestJson.optString("service_city")
            state = requestJson.optString("service_state")
            latitude = if (requestJson.has("service_latitude") && !requestJson.isNull("service_latitude")) requestJson.optDouble("service_latitude") else null
            longitude = if (requestJson.has("service_longitude") && !requestJson.isNull("service_longitude")) requestJson.optDouble("service_longitude") else null
            urgency = requestJson.optString("urgency").ifBlank { "Normal" }.replaceFirstChar { it.uppercase() }
        }
        accessToken?.let { token ->
            categoryOptions = withContext(Dispatchers.IO) {
                val rows = fetchSupabaseRows("service_categories", "select=name&is_active=eq.true&order=name.asc", token)
                (0 until rows.length()).map { rows.getJSONObject(it).optString("name") }.filter { it.isNotBlank() }
            }
        }
    }
    val isServiceRequest = requestJson.has("service_type") && requestJson.has("user_id")
    val isContractor = requestJson.has("company_name") && requestJson.has("user_id")
    val isCustomer = requestJson.optString("role") == "customer"
    val isChangeRequest = requestJson.has("request_type") && requestJson.has("requested_changes")
    val isProtectionClaim = requestJson.has("purchase_id") && requestJson.has("reason")
    val isMaintenanceSetting = requestJson.has("maintenance_mode")
    val isServiceCategory = requestJson.has("is_active") && requestJson.has("slug")
    val isBlocked = requestJson.optString("account_status") == "blocked"
    val customerBlocked = requestJson.optString("customer_account_status") == "blocked"
    val requestedChanges = requestJson.optJSONObject("requested_changes") ?: JSONObject()
    fun runAdminAction(functionName: String, payload: JSONObject, failure: String) {
        val token = accessToken
        if (token == null) { actionError = "Admin session expired. Sign in again."; return }
        scope.launch {
            actionBusy = true
            actionError = ""
            try {
                withContext(Dispatchers.IO) { callSupabaseRpc(functionName, payload, token) }
                onActionComplete()
            } catch (e: Exception) { actionError = e.message ?: failure }
            finally { actionBusy = false }
        }
    }
    fun runAdminPatch(table: String, payload: JSONObject, failure: String) {
        val token = accessToken
        if (token == null) { actionError = "Admin session expired. Sign in again."; return }
        scope.launch {
            actionBusy = true
            actionError = ""
            try {
                withContext(Dispatchers.IO) { patchSupabaseRow(table, record.id, payload, token) }
                onActionComplete()
            } catch (e: Exception) { actionError = e.message ?: failure }
            finally { actionBusy = false }
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TextButton(onClick = onBack) { Text("‹ Back to list", color = ZelpxOrange) }
        Text(record.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        if (record.subtitle.isNotBlank()) Text(record.subtitle, color = ZelpxOrange)
        if (record.fullDetails.isNotBlank() || record.details.isNotBlank()) {
            Divider(color = Color(0xFFE7E2DE))
            Text(if (isContractor) "Contractor information" else "Details",
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(
                (record.fullDetails.ifBlank { record.details }).replace("\\n", "\n").replace("\\r", ""),
                color = Color(0xFF555555),
                fontSize = 14.sp,
                lineHeight = 21.sp
            )
        }
        val linkedLeadId = requestJson.optString("lead_id").takeUnless { it.isBlank() || it == "null" }
        if (isServiceRequest && requestJson.optString("status").equals("new", ignoreCase = true) && linkedLeadId == null) {
            Divider(color = Color(0xFFE7E2DE))
            Text("MANUAL LEAD VERIFICATION", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
            val manualStatus = requestJson.optString("admin_verification_status").ifBlank { "pending" }
            val verificationMode = requestJson.optString("admin_verification_mode").ifBlank { "not selected" }
            Text("Status: " + manualStatus.replaceFirstChar { it.uppercase() },
                color = when (manualStatus) { "approved" -> Color(0xFF247A43); "rejected" -> Color(0xFFB3261E); else -> Color(0xFFB26A16) },
                fontWeight = FontWeight.SemiBold)
            Text("Verification mode: " + verificationMode.replace('_', ' ').replaceFirstChar { it.uppercase() },
                color = Color(0xFF666666), fontSize = 13.sp)
            Text("Automatic checks are shown above. A person must review the request and approve it manually before it can be published.",
                color = Color(0xFF666666), fontSize = 13.sp, lineHeight = 18.sp)
            OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                label = { Text("Manual verification note (optional)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                runAdminAction("admin_set_service_request_verification",
                    JSONObject().put("p_request_id", record.id).put("p_mode", "manual")
                        .put("p_decision", "approved").put("p_note", blockReason.trim()),
                    "Unable to approve manual lead verification.")
            }, enabled = !actionBusy && manualStatus != "approved", modifier = Modifier.fillMaxWidth()) {
                Text(if (manualStatus == "approved" && verificationMode == "manual") "Manually Verified ✓" else "Approve Manual Verification")
            }
            OutlinedButton(onClick = {
                runAdminAction("admin_set_service_request_verification",
                    JSONObject().put("p_request_id", record.id).put("p_mode", "manual")
                        .put("p_decision", "rejected").put("p_note", blockReason.trim()),
                    "Unable to reject manual lead verification.")
            }, enabled = !actionBusy && manualStatus != "rejected", modifier = Modifier.fillMaxWidth()) {
                Text("Reject Lead Verification", color = Color(0xFFB3261E))
            }
            OutlinedButton(onClick = {
                runAdminAction("admin_set_service_request_verification",
                    JSONObject().put("p_request_id", record.id).put("p_mode", "manual")
                        .put("p_decision", "pending").put("p_note", blockReason.trim()),
                    "Unable to reset manual lead verification.")
            }, enabled = !actionBusy && (manualStatus != "pending" || verificationMode != "manual"), modifier = Modifier.fillMaxWidth()) {
                Text("Return to Manual Review")
            }
            if (requestJson.optString("admin_verification_reviewed_at").isNotBlank()) {
                Text("Reviewed at: " + requestJson.optString("admin_verification_reviewed_at"),
                    color = Color(0xFF666666), fontSize = 12.sp)
            }
            Divider(color = Color(0xFFE7E2DE))
            Text("SERVICE CATEGORY", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF666666))
            Box {
                OutlinedButton(onClick = { categoryMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(serviceCategory.ifBlank { "Select service category" }, modifier = Modifier.weight(1f))
                    Text("⌄")
                }
                DropdownMenu(expanded = categoryMenuExpanded, onDismissRequest = { categoryMenuExpanded = false }) {
                    categoryOptions.forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { serviceCategory = option; categoryMenuExpanded = false })
                    }
                }
            }
            Text("VERIFIED ZIP CODE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF666666))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = zipCode, onValueChange = { zipCode = it.filter(Char::isDigit).take(5); zipStatus = "" },
                    label = { Text("5-digit ZIP") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedButton(enabled = !zipBusy && zipCode.length == 5, onClick = {
                    scope.launch {
                        zipBusy = true; zipStatus = ""
                        try {
                            val place = withContext(Dispatchers.IO) { lookupUsZipDetails(zipCode) }
                            city = place.optString("city")
                            state = place.optString("state")
                            latitude = place.optDouble("latitude")
                            longitude = place.optDouble("longitude")
                            zipStatus = "ZIP verified. Check the city and state before publishing."
                        } catch (e: Exception) { zipStatus = e.message ?: "ZIP could not be verified." }
                        finally { zipBusy = false }
                    }
                }) { if (zipBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Verify ZIP") }
            }
            if (zipStatus.isNotBlank()) Text(zipStatus, color = if (zipStatus.startsWith("ZIP verified")) Color(0xFF247A43) else Color(0xFFB3261E), fontSize = 12.sp)
            OutlinedTextField(value = city, onValueChange = { city = it }, label = { Text("Verified city") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = state, onValueChange = { state = it }, label = { Text("State") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Box {
                OutlinedButton(onClick = { urgencyMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Urgency: $urgency", modifier = Modifier.weight(1f))
                    Text("⌄")
                }
                DropdownMenu(expanded = urgencyMenuExpanded, onDismissRequest = { urgencyMenuExpanded = false }) {
                    listOf("Normal", "Urgent", "Emergency").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { urgency = option; urgencyMenuExpanded = false })
                    }
                }
            }
            Divider(color = Color(0xFFE7E2DE))
            Text("ADMIN VERIFICATION REQUIRED", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
            Text("This request cannot be published until an administrator personally reviews the customer information, job details, address and automatic verification results.", color = Color(0xFF666666), fontSize = 13.sp, lineHeight = 18.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = adminReviewConfirmed, onCheckedChange = { adminReviewConfirmed = it })
                Text("I reviewed and verified this lead", color = Ink, fontSize = 14.sp)
            }
            Text("LEAD PRICE (USD) — ADMIN SETS PRICE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF666666))
            OutlinedTextField(value = priceText, onValueChange = { priceText = it.filter { c -> c.isDigit() || c == '.' } },
                label = { Text("Enter lead price") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("This price is for one service only.\n\nREGULAR LEAD — one service from the homepage ZIP form or customer request form.",
                color = Color(0xFF666666), fontSize = 13.sp, lineHeight = 19.sp)
            Button(onClick = {
                val token = accessToken
                val amount = priceText.toBigDecimalOrNull()
                if (token == null) actionError = "Admin session expired. Sign in again."
                else if (zipCode.length != 5 || city.isBlank() || state.isBlank() || latitude == null || longitude == null) actionError = "Verify the 5-digit ZIP and confirm city and state."
                else if (serviceCategory.isBlank()) actionError = "Choose a service category."
                else if (amount == null || amount <= java.math.BigDecimal.ZERO) actionError = "Enter a valid lead price."
                else scope.launch {
                    actionBusy = true; actionError = ""
                    try {
                        withContext(Dispatchers.IO) {
                            val payload = JSONObject()
                                .put("p_request_id", record.id).put("p_zip_code", zipCode)
                                .put("p_city", city.trim()).put("p_state", state.trim())
                                .put("p_urgency", urgency.trim().lowercase())
                                .put("p_price_cents", amount.multiply(java.math.BigDecimal(100)).toInt())
                                .put("p_service_category", serviceCategory.trim())
                                .put("p_latitude", latitude!!)
                                .put("p_longitude", longitude!!)
                            callSupabaseRpc("admin_publish_service_request", payload, token)
                        }
                        onActionComplete()
                    } catch (e: Exception) { actionError = e.message ?: "Unable to publish request." }
                    finally { actionBusy = false }
                }
            }, enabled = !actionBusy && adminReviewConfirmed && priceText.isNotBlank() && zipCode.length == 5 && city.isNotBlank() && state.isNotBlank(),
                modifier = Modifier.fillMaxWidth()) {
                if (actionBusy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp) else Text("Verify and publish Regular Lead")
            }
            OutlinedButton(onClick = {
                runAdminAction("admin_decline_service_request",
                    JSONObject().put("p_request_id", record.id),
                    "Unable to decline this service request.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Decline request", color = Color(0xFFB3261E))
            }
            OutlinedButton(onClick = { showDeleteConfirm = true }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Delete request", color = Color(0xFFB3261E))
            }
            if (showDeleteConfirm) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirm = false },
                    title = { Text("Delete this request?") },
                    text = { Text("This permanently deletes the unpublished customer request and its automatic verification record. This action cannot be undone.") },
                    confirmButton = {
                        TextButton(onClick = {
                            showDeleteConfirm = false
                            val token = accessToken ?: return@TextButton
                            scope.launch {
                                actionBusy = true; actionError = ""
                                try {
                                    withContext(Dispatchers.IO) { callSupabaseRpc("admin_delete_unpublished_service_request", JSONObject().put("p_request_id", record.id), token) }
                                    onActionComplete()
                                } catch (e: Exception) { actionError = e.message ?: "Unable to delete request." }
                                finally { actionBusy = false }
                            }
                        }) { Text("Delete", color = Color(0xFFB3261E)) }
                    },
                    dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
                )
            }
            if (actionError.isNotBlank()) Text(actionError, color = Color(0xFFB3261E), fontSize = 13.sp)
        }
        if (isServiceRequest && requestJson.optString("lead_id").isNotBlank() && requestJson.optString("lead_id") != "null") {
            Divider(color = Color(0xFFE7E2DE))
            Text("Published marketplace lead", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("This request is already published and visible in the contractor marketplace.",
                color = Color(0xFF666666), fontSize = 13.sp)
            OutlinedButton(onClick = {
                scope.launch {
                    actionBusy = true
                    actionError = ""
                    try {
                        withContext(Dispatchers.IO) {
                            patchSupabaseRow("leads", requestJson.optString("lead_id"),
                                JSONObject().put("status", "removed"), accessToken ?: error("Admin session expired."))
                        }
                        onActionComplete()
                    } catch (e: Exception) { actionError = e.message ?: "Unable to remove lead from marketplace." }
                    finally { actionBusy = false }
                }
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Remove Lead from Marketplace", color = Color(0xFFB3261E))
            }
        }
        if (isContractor) {
            Divider(color = Color(0xFFE7E2DE))
            Text("Administrator controls", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            if (record.section == "New Contractor Registrations") {
                Text("Choose how this registration should be approved. Account approval does not verify a company or state license.",
                    color = Color(0xFF666666), fontSize = 13.sp)
                Button(onClick = {
                    scope.launch {
                        actionBusy = true; actionError = ""
                        try {
                            val result = withContext(Dispatchers.IO) {
                                callSupabaseFunction("admin-review-contractor",
                                    JSONObject().put("contractor_id", record.id).put("decision", "approve"),
                                    accessToken ?: error("Admin session expired."))
                            }
                            val emailSent = result.optBoolean("email_sent")
                            actionError = if (emailSent) "Account approved. License review remains pending. Email sent." else "Account approved. License review remains pending. Warning: email was not sent."
                            onActionComplete()
                        } catch (e: Exception) { actionError = e.message ?: "Unable to approve registration." }
                        finally { actionBusy = false }
                    }
                }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Approve account — license review pending") }
                OutlinedButton(onClick = {
                    scope.launch {
                        actionBusy = true; actionError = ""
                        try {
                            val result = withContext(Dispatchers.IO) {
                                callSupabaseFunction("admin-review-contractor",
                                    JSONObject().put("contractor_id", record.id).put("decision", "approve_without_license"),
                                    accessToken ?: error("Admin session expired."))
                            }
                            val emailSent = result.optBoolean("email_sent")
                            actionError = if (emailSent) "Account approved without a license. Licensed work remains blocked. Email sent." else "Account approved without a license. Warning: email was not sent."
                            onActionComplete()
                        } catch (e: Exception) { actionError = e.message ?: "Unable to approve registration." }
                        finally { actionBusy = false }
                    }
                }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Approve account — no license") }
                OutlinedButton(onClick = {
                    scope.launch {
                        actionBusy = true; actionError = ""
                        try {
                            withContext(Dispatchers.IO) {
                                callSupabaseFunction("admin-review-contractor",
                                    JSONObject().put("contractor_id", record.id).put("decision", "reject"),
                                    accessToken ?: error("Admin session expired."))
                            }
                            onActionComplete()
                        } catch (e: Exception) { actionError = e.message ?: "Unable to reject registration." }
                        finally { actionBusy = false }
                    }
                }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Reject Registration", color = Color(0xFFB3261E)) }
            }
            if (requestJson.optString("verification_status") == "pending" && record.section != "New Contractor Registrations") {
                Button(onClick = { runAdminAction("admin_approve_contractor", JSONObject().put("p_contractor_id", record.id), "Unable to approve contractor.") },
                    enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Approve Contractor") }
                OutlinedButton(onClick = { runAdminAction("admin_reject_contractor", JSONObject().put("p_contractor_id", record.id), "Unable to decline contractor.") },
                    enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Decline Contractor") }
            }
            if (requestJson.optBoolean("has_license") && requestJson.optString("license_review_status") != "verified") {
                OutlinedButton(onClick = { runAdminAction("admin_verify_contractor_company_license", JSONObject().put("p_contractor_id", record.id), "Unable to verify company license.") },
                    enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Verify Company License") }
            }
            Text("Current account status: " + requestJson.optString("account_status", "active").replaceFirstChar { it.uppercase() },
                color = if (isBlocked) Color(0xFFB3261E) else Color(0xFF247A43), fontWeight = FontWeight.SemiBold)
            if (!isBlocked) {
                OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                    label = { Text("Reason for blocking (optional)") }, modifier = Modifier.fillMaxWidth())
            }
            Button(onClick = {
                val token = accessToken
                if (token == null) actionError = "Admin session expired. Sign in again."
                else scope.launch {
                    actionBusy = true; actionError = ""
                    try {
                        withContext(Dispatchers.IO) {
                            callSupabaseRpc("admin_set_contractor_block_status",
                                JSONObject().put("p_contractor_id", record.id).put("p_blocked", !isBlocked)
                                    .put("p_reason", if (isBlocked) JSONObject.NULL else blockReason.trim().ifBlank { JSONObject.NULL }),
                                token)
                        }
                        onActionComplete()
                    } catch (e: Exception) { actionError = e.message ?: "Unable to update contractor status." }
                    finally { actionBusy = false }
                }
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = if (isBlocked) Color(0xFF247A43) else Color(0xFFB3261E))) {
                if (actionBusy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                else Text(if (isBlocked) "Unblock Contractor" else "Block Contractor")
            }
            if (actionError.isNotBlank()) Text(actionError, color = Color(0xFFB3261E), fontSize = 13.sp)
        }
        if (isCustomer) {
            Divider(color = Color(0xFFE7E2DE))
            Text("Administrator controls", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("Account status: " + requestJson.optString("customer_account_status", "active"),
                color = if (customerBlocked) Color(0xFFB3261E) else Color(0xFF247A43))
            if (!customerBlocked) OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                label = { Text("Reason for blocking (optional)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                runAdminAction("admin_set_customer_account_status",
                    JSONObject().put("p_user_id", record.id)
                        .put("p_status", if (customerBlocked) "active" else "blocked")
                        .put("p_reason", if (customerBlocked) JSONObject.NULL else blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to update customer account.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = if (customerBlocked) Color(0xFF247A43) else Color(0xFFB3261E))) {
                Text(if (customerBlocked) "Unblock Customer" else "Block Customer")
            }
        }
        if (isChangeRequest && requestJson.optString("status") == "pending") {
            Divider(color = Color(0xFFE7E2DE))
            Text("Review contractor changes", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                label = { Text("Admin review note (optional)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val decision = if (requestJson.optString("request_type") == "company_profile" && requestedChanges.optBoolean("has_license"))
                    "approved_with_license" else "approved_without_license"
                runAdminAction("admin_approve_contractor_change_request_with_cleanup",
                    JSONObject().put("p_request_id", record.id).put("p_decision", decision)
                        .put("p_admin_note", blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to approve contractor changes.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Approve Changes") }
            OutlinedButton(onClick = {
                runAdminAction("admin_approve_contractor_change_request_with_cleanup",
                    JSONObject().put("p_request_id", record.id).put("p_decision", "rejected")
                        .put("p_admin_note", blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to decline contractor changes.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Decline Changes") }
        }
        if (isMaintenanceSetting) {
            Divider(color = Color(0xFFE7E2DE))
            Text("Maintenance controls", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(if (requestJson.optBoolean("maintenance_mode")) "Maintenance mode is ON" else "Maintenance mode is OFF",
                color = if (requestJson.optBoolean("maintenance_mode")) Color(0xFFB3261E) else Color(0xFF247A43))
            OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                label = { Text("Maintenance message") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                runAdminPatch("site_settings",
                    JSONObject().put("maintenance_mode", !requestJson.optBoolean("maintenance_mode"))
                        .put("maintenance_message", blockReason.trim().ifBlank { "ZELPX is temporarily unavailable for maintenance." })
                        .put("updated_at", java.time.Instant.now().toString()),
                    "Unable to update maintenance mode.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = if (requestJson.optBoolean("maintenance_mode")) Color(0xFF247A43) else ZelpxOrange)) {
                Text(if (requestJson.optBoolean("maintenance_mode")) "Turn Maintenance OFF" else "Turn Maintenance ON")
            }
        }
        if (isServiceCategory) {
            Divider(color = Color(0xFFE7E2DE))
            Text("Category controls", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(if (requestJson.optBoolean("is_active")) "Category is active" else "Category is inactive",
                color = if (requestJson.optBoolean("is_active")) Color(0xFF247A43) else Color(0xFFB3261E))
            Button(onClick = {
                runAdminPatch("service_categories", JSONObject().put("is_active", !requestJson.optBoolean("is_active")),
                    "Unable to update service category.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) {
                Text(if (requestJson.optBoolean("is_active")) "Deactivate Category" else "Activate Category")
            }
        }
        if (isProtectionClaim && requestJson.optString("status") !in listOf("refunded", "refund_rejected")) {
            Divider(color = Color(0xFFE7E2DE))
            Text("Lead protection decision", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            OutlinedTextField(value = blockReason, onValueChange = { blockReason = it },
                label = { Text("Admin note (optional)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                runAdminAction("admin_resolve_lead_protection_claim",
                    JSONObject().put("p_claim_id", record.id).put("p_decision", "approve")
                        .put("p_admin_note", blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to approve protection claim.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Approve Refund") }
            OutlinedButton(onClick = {
                runAdminAction("admin_resolve_lead_protection_claim",
                    JSONObject().put("p_claim_id", record.id).put("p_decision", "hold")
                        .put("p_admin_note", blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to place claim on hold.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Put on Hold") }
            OutlinedButton(onClick = {
                runAdminAction("admin_resolve_lead_protection_claim",
                    JSONObject().put("p_claim_id", record.id).put("p_decision", "reject")
                        .put("p_admin_note", blockReason.trim().ifBlank { JSONObject.NULL }),
                    "Unable to reject protection claim.")
            }, enabled = !actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Reject Claim") }
        }
        if ((isCustomer || isChangeRequest || isProtectionClaim) && actionError.isNotBlank()) {
            Text(actionError, color = Color(0xFFB3261E), fontSize = 13.sp)
        }
    }
}

private fun lookupUsZipDetails(zip: String): JSONObject {
    require(zip.matches(Regex("\\d{5}"))) { "Enter a valid 5-digit US ZIP code." }
    val connection = URL("https://api.zippopotam.us/us/$zip").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 12000
        connection.readTimeout = 12000
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error("This ZIP code was not found. Enter a valid US ZIP code.")
        val place = JSONObject(body).optJSONArray("places")?.optJSONObject(0) ?: error("ZIP lookup returned no city or state.")
        return JSONObject().put("city", place.optString("place name")).put("state", place.optString("state abbreviation"))
            .put("latitude", place.optString("latitude").toDoubleOrNull() ?: error("ZIP lookup did not return latitude."))
            .put("longitude", place.optString("longitude").toDoubleOrNull() ?: error("ZIP lookup did not return longitude."))
    } finally { connection.disconnect() }
}

private fun patchSupabaseRow(table: String, id: String, payload: JSONObject, accessToken: String) {
    val encodedId = java.net.URLEncoder.encode(id, "UTF-8")
    val connection = URL("$SUPABASE_URL/rest/v1/$table?id=eq.$encodedId").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "PATCH"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Prefer", "return=minimal")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        if (status !in 200..299) {
            val stream = connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            error(runCatching { JSONObject(body).optString("message") }.getOrDefault(body).ifBlank { "Admin update failed (HTTP $status)." })
        }
    } finally { connection.disconnect() }
}

private fun callSupabaseFunction(functionName: String, payload: JSONObject, accessToken: String): JSONObject {
    val connection = URL("$SUPABASE_URL/functions/v1/$functionName").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 25000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        val json = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        if (status !in 200..299) error(json.optString("error", json.optString("message", "Admin function failed (HTTP $status).")))
        if (json.has("error") && !json.isNull("error")) error(json.optString("error"))
        return json
    } finally { connection.disconnect() }
}

private fun callSupabaseRpc(functionName: String, payload: JSONObject, accessToken: String): String {
    val connection = URL("$SUPABASE_URL/rest/v1/rpc/$functionName").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error(runCatching { JSONObject(body).optString("message") }.getOrDefault(body).ifBlank { "Admin action failed (HTTP $status)." })
        return body
    } finally { connection.disconnect() }
}

private fun loadAdminSection(title: String, accessToken: String): List<AdminRecord> {
    val config = when (title) {
        "Contractors", "Find Contractors", "New Contractor Registrations", "Unlicensed Contractors" -> Triple("contractors", "select=id,user_id,company_name,email,contractor_phone,verification_status,account_status,blocked_at,block_reason,service_address,service_city,service_state,service_zip_code,service_radius_miles,has_license,license_number,license_state,license_type,license_expiration_date,license_review_status,license_review_notes,license_number_2,license_state_2,license_type_2,insurance_agency_name,insurance_policy_number,insurance_expiration_date,insurance_review_status,insurance_agent_phone,has_insurance_certificate,created_at", "created_at")
        "Customers" -> Triple("profiles", "select=id,role,full_name,phone,customer_address,customer_city,customer_state,customer_zip_code,customer_account_status,customer_block_reason,created_at&role=eq.customer", "created_at")
        "New Leads", "Verified Leads" -> Triple("service_requests", "select=id,service_type,description,status,created_at,property_address,preferred_time,service_city,service_state,service_zip_code,service_latitude,service_longitude,urgency,request_type,lead_id,user_id,customer_budget_cents,customer_budget_choice,admin_verification_status,admin_verification_mode,admin_verification_note,admin_verification_reviewed_at", "created_at")
        "Lead Pricing" -> Triple("service_categories", "select=id,name,slug,is_active,created_at", "created_at")
        "Contractor Activity" -> Triple("contractor_change_requests", "select=id,contractor_id,user_id,request_type,requested_changes,status,admin_note,reviewed_at,created_at", "created_at")
        "Payments & Revenue" -> Triple("lead_purchases", "select=id,lead_id,contractor_id,price_cents,purchased_at,hidden_at,retention_kept_at", "purchased_at")
        "Fraud Protection", "Refund Requests" -> Triple("lead_protection_claims", "select=id,purchase_id,lead_id,contractor_id,reason,details,status,admin_note,reviewed_at,created_at", "created_at")
        "Maintenance Mode" -> Triple("site_settings", "select=id,maintenance_mode,maintenance_message,updated_at,updated_by", "updated_at")
        else -> error("Unknown administration section.")
    }
    val professionNames = HashMap<String, String>()
    val customerProfileNames = HashMap<String, String>()
    val contractorServices = HashMap<String, MutableList<String>>()
    val contractorQualifications = HashMap<String, MutableList<String>>()
    val rows = if (title == "New Contractor Registrations") {
        val response = callSupabaseFunction("admin-list-new-contractors", JSONObject(), accessToken)
        response.optJSONArray("contractors") ?: JSONArray()
    } else if (title == "New Leads" || title == "Verified Leads") {
        val allRequests = fetchSupabaseRpcRows("admin_list_service_requests", JSONObject(), accessToken)
        val pendingRequests = JSONArray()
        val customerIds = LinkedHashSet<String>()
        for (i in 0 until allRequests.length()) {
            val request = allRequests.getJSONObject(i)
            val leadId = request.optString("lead_id")
            val status = request.optString("status").lowercase()
            val isPublished = leadId.isNotBlank() && leadId != "null" || status == "published"
            val include = if (title == "Verified Leads") isPublished else !isPublished && status == "new"
            if (include) {
                pendingRequests.put(request)
                request.optString("user_id").takeIf { it.isNotBlank() && it != "null" }?.let { customerIds.add(it) }
            }
        }
        if (customerIds.isNotEmpty()) {
            val ids = JSONArray()
            customerIds.forEach { ids.put(it) }
            val profiles = fetchSupabaseRpcRows("admin_get_customer_profiles", JSONObject().put("p_user_ids", ids), accessToken)
            for (i in 0 until profiles.length()) {
                val profile = profiles.getJSONObject(i)
                customerProfileNames[profile.optString("user_id")] = profile.optString("full_name") + " • " + profile.optString("phone")
            }
        }
        val requestIds = LinkedHashSet<String>()
        for (i in 0 until pendingRequests.length()) pendingRequests.getJSONObject(i).optString("id").takeIf { it.isNotBlank() }?.let { requestIds.add(it) }
        if (requestIds.isNotEmpty()) {
            val encoded = java.net.URLEncoder.encode(requestIds.joinToString(","), "UTF-8")
            val checks = fetchSupabaseRows("lead_verification_checks", "select=request_id,risk_score,risk_level,checks,checked_at&request_id=in.($encoded)", accessToken)
            val checksByRequest = HashMap<String, JSONObject>()
            for (i in 0 until checks.length()) {
                val item = checks.getJSONObject(i)
                checksByRequest[item.optString("request_id")] = item
            }
            for (i in 0 until pendingRequests.length()) {
                val request = pendingRequests.getJSONObject(i)
                checksByRequest[request.optString("id")]?.let { request.put("automatic_verification", it) }
            }
        }
        pendingRequests
    } else if (title == "Unlicensed Contractors") {
        fetchSupabaseRpcRows("admin_list_unlicensed_contractors", JSONObject(), accessToken)
    } else {
        val query = when (title) {
            "New Contractor Registrations" -> config.second + "&verification_status=eq.pending"
            else -> config.second
        }
        fetchSupabaseRows(config.first, query + "&order=" + config.third + ".desc&limit=1000", accessToken)
    }
    if (title in listOf("Contractors", "Find Contractors", "New Contractor Registrations", "Unlicensed Contractors")) {
        val contractorIds = LinkedHashSet<String>()
        for (i in 0 until rows.length()) rows.getJSONObject(i).optString("id").takeIf { it.isNotBlank() }?.let { contractorIds.add(it) }
        if (contractorIds.isNotEmpty()) {
            val encoded = java.net.URLEncoder.encode(contractorIds.joinToString(","), "UTF-8")
            val categoryLinks = fetchSupabaseRows("contractor_service_categories", "select=contractor_id,category_id&contractor_id=in.($encoded)", accessToken)
            val categoryIds = LinkedHashSet<String>()
            for (i in 0 until categoryLinks.length()) categoryLinks.getJSONObject(i).optString("category_id").takeIf { it.isNotBlank() }?.let { categoryIds.add(it) }
            val categoryNames = HashMap<String, String>()
            if (categoryIds.isNotEmpty()) {
                val ids = java.net.URLEncoder.encode(categoryIds.joinToString(","), "UTF-8")
                val categories = fetchSupabaseRows("service_categories", "select=id,name&id=in.($ids)", accessToken)
                for (i in 0 until categories.length()) { val item = categories.getJSONObject(i); categoryNames[item.optString("id")] = item.optString("name") }
            }
            for (i in 0 until categoryLinks.length()) {
                val item = categoryLinks.getJSONObject(i)
                val name = categoryNames[item.optString("category_id")] ?: continue
                contractorServices.getOrPut(item.optString("contractor_id")) { mutableListOf() }.add(name)
            }
            val qualifications = fetchSupabaseRows("contractor_profession_qualifications",
                "select=contractor_id,profession_id,state_code,license_required_at_registration,license_number,license_type,issuing_authority,license_expiration_date,verification_status,work_role&contractor_id=in.($encoded)", accessToken)
            val professionIds = LinkedHashSet<String>()
            for (i in 0 until qualifications.length()) qualifications.getJSONObject(i).optString("profession_id").takeIf { it.isNotBlank() }?.let { professionIds.add(it) }
            val qualificationNames = HashMap<String, String>()
            if (professionIds.isNotEmpty()) {
                val ids = java.net.URLEncoder.encode(professionIds.joinToString(","), "UTF-8")
                val catalog = fetchSupabaseRows("zelpx_professions", "select=id,profession_name&id=in.($ids)", accessToken)
                for (i in 0 until catalog.length()) { val item = catalog.getJSONObject(i); qualificationNames[item.optString("id")] = item.optString("profession_name") }
            }
            for (i in 0 until qualifications.length()) {
                val item = qualifications.getJSONObject(i)
                val profession = qualificationNames[item.optString("profession_id")] ?: "Profession"
                val required = if (item.optBoolean("license_required_at_registration")) "License required" else "No license required"
                val status = item.optString("verification_status").ifBlank { "Not provided" }.replace('_', ' ')
                val number = item.optString("license_number").takeIf { it.isNotBlank() }?.let { " • License $it" }.orEmpty()
                val state = item.optString("state_code").takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                contractorQualifications.getOrPut(item.optString("contractor_id")) { mutableListOf() }.add("$profession — $required — $status$state$number")
            }
        }
    }
    if (title == "Contractor Activity") {
        val professionIds = LinkedHashSet<String>()
        for (i in 0 until rows.length()) {
            val changes = runCatching { rows.getJSONObject(i).optJSONObject("requested_changes") }.getOrNull() ?: continue
            val items = changes.optJSONArray("items") ?: continue
            for (j in 0 until items.length()) {
                val id = items.optJSONObject(j)?.optString("profession_id").orEmpty()
                if (id.isNotBlank()) professionIds.add(id)
            }
        }
        if (professionIds.isNotEmpty()) {
            val encodedIds = java.net.URLEncoder.encode(professionIds.joinToString(","), "UTF-8")
            val catalog = fetchSupabaseRows("zelpx_professions", "select=id,profession_name&id=in.($encodedIds)", accessToken)
            for (i in 0 until catalog.length()) {
                val item = catalog.getJSONObject(i)
                professionNames[item.optString("id")] = item.optString("profession_name")
            }
        }
    }
    val result = ArrayList<AdminRecord>()
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        fun value(key: String): String = row.optString(key).takeUnless { it == "null" } ?: ""
        val record = when (title) {
            "Contractors", "Find Contractors", "New Contractor Registrations", "Unlicensed Contractors" -> {
                val serviceLines = contractorServices[value("id")].orEmpty()
                val qualificationLines = contractorQualifications[value("id")].orEmpty()
                val details = buildList {
                    add("Account status: " + value("account_status").ifBlank { "active" })
                    add("Verification: " + value("verification_status").ifBlank { "Not provided" })
                    add("Address: " + listOf(value("service_address"), value("service_city"), value("service_state"), value("service_zip_code")).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Not provided" })
                    add("Services / Categories: " + serviceLines.joinToString(", ").ifBlank { "Not provided" })
                    add("Professions selected at registration: " + qualificationLines.joinToString("\\n").ifBlank { "Not provided" })
                    add("Has license: " + if (row.has("has_license") && !row.isNull("has_license")) value("has_license") else "Not provided")
                    add("Primary license: " + listOf(value("license_number"), value("license_type"), value("license_state"), value("license_expiration_date")).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Not provided" })
                    add("Second license: " + listOf(value("license_number_2"), value("license_type_2"), value("license_state_2")).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Not provided" })
                    add("License review: " + value("license_review_status").ifBlank { "Not provided" })
                    add("License review notes: " + value("license_review_notes").ifBlank { "None" })
                    add("Insurance provided: " + if (row.has("has_insurance_certificate") && !row.isNull("has_insurance_certificate")) value("has_insurance_certificate") else "Not provided")
                    add("Insurance company: " + value("insurance_agency_name").ifBlank { "Not provided" })
                    add("Insurance policy number: " + value("insurance_policy_number").ifBlank { "Not provided" })
                    add("Insurance agent phone: " + value("insurance_agent_phone").ifBlank { "Not provided" })
                    add("Insurance expiration: " + value("insurance_expiration_date").ifBlank { "Not provided" })
                    add("Insurance review: " + value("insurance_review_status").ifBlank { "Not provided" })
                    if (value("block_reason").isNotBlank()) add("Block reason: " + value("block_reason"))
                }
                AdminRecord(value("id"), value("company_name").ifBlank { "Contractor account" },
                    listOf(value("email"), value("contractor_phone")).filter { it.isNotBlank() }.joinToString(" • "),
                    details.joinToString("\\n"), row.toString(2), details.joinToString("\\n"), title)
            }
            "Customers" -> AdminRecord(value("id"), value("full_name").ifBlank { "Customer account" }, value("phone"),
                listOf(value("customer_address"), value("customer_city"), value("customer_state"), value("customer_zip_code"), value("customer_account_status")).filter { it.isNotBlank() }.joinToString(" • "), row.toString(2))
            "New Leads", "Verified Leads" -> {
                val category = value("service_type").ifBlank { "Customer service request" }
                val location = listOf(value("property_address"), value("service_city"), value("service_state"), value("service_zip_code"))
                    .filter { it.isNotBlank() }.joinToString(", ")
                val status = value("status").ifBlank { "new" }.replace('_', ' ').replaceFirstChar { it.uppercase() }
                val preview = value("description").lineSequence().map { it.trim() }
                    .firstOrNull { it.isNotBlank() }?.take(160)
                    .orEmpty().ifBlank { "No project description provided." }
                val customer = customerProfileNames[value("user_id")].orEmpty()
                val verification = row.optJSONObject("automatic_verification") ?: JSONObject()
                val checks = verification.optJSONObject("checks") ?: JSONObject()
                val detailLines = listOf(
                    "Submitted: " + value("created_at"),
                    "Customer: " + customer.substringBefore(" • "),
                    "Phone: " + customer.substringAfter(" • ", "").ifBlank { "Not provided" },
                    "Address: " + value("property_address").ifBlank { "Not provided" },
                    "Customer project budget: " + value("customer_budget_choice").ifBlank {
                        value("customer_budget_cents").toLongOrNull()?.let { "$" + "%.2f".format(it / 100.0) } ?: "Not specified"
                    },
                    "Preferred time: " + value("preferred_time").ifBlank { "Not specified" },
                    "Request ID: " + value("id"),
                    "JOB DETAILS",
                    category,
                    value("description"),
                    "Automatic verification",
                    "Risk: " + verification.optString("risk_level", "Not available").uppercase() + " • Score " + verification.optString("risk_score", "—") + "/100",
                    "Email confirmed: " + if (checks.optBoolean("email_confirmed")) "OK" else "Needs attention",
                    "Phone confirmed by SMS: " + if (checks.optBoolean("phone_sms_confirmed")) "OK" else "Needs attention",
                    "ZIP format valid: " + if (checks.optBoolean("zip_format_valid")) "OK" else "Needs attention",
                    "Possible repeat request from same customer: " + if (checks.optBoolean("same_customer_duplicate")) "Needs attention" else "OK",
                    "Repeated description detected: " + if (checks.optBoolean("duplicate_description")) "Needs attention" else "OK",
                    "Multiple requests within 24 hours: " + if (checks.optBoolean("high_submission_frequency")) "Needs attention" else "OK",
                    "Photo reuse: not checked — customer photo upload is not enabled yet.",
                    "Checked: " + verification.optString("checked_at", "Not checked"),
                    "Linked marketplace lead: " + value("lead_id").ifBlank { "Not published yet" }
                ).filterNot { it.endsWith(": ") }
                AdminRecord(value("id"), category, value("created_at") + " • " + listOf(value("service_city"), value("service_state"), value("service_zip_code")).filter { it.isNotBlank() }.joinToString(", ") + " • " + status.lowercase(),
                    "Customer: " + customer.substringBefore(" • ") + if (customer.contains(" • ")) " • " + customer.substringAfter(" • ") else "", row.toString(2), detailLines.joinToString("\\n"))
            }
            "Lead Pricing" -> AdminRecord(value("id"), value("name"), value("slug"), if (row.optBoolean("is_active")) "Active" else "Inactive", row.toString(2))
            "Contractor Activity" -> {
                val requestType = value("request_type").ifBlank { "Profile change request" }
                val changes = runCatching { row.optJSONObject("requested_changes") ?: JSONObject(value("requested_changes")) }.getOrNull()
                val readable = ArrayList<String>()
                if (changes != null && requestType == "profession_qualifications") {
                    val state = changes.optString("state_code")
                    val role = changes.optString("work_role").replaceFirstChar { it.uppercase() }
                    if (state.isNotBlank()) readable.add("State: $state")
                    if (role.isNotBlank()) readable.add("Work role: $role")
                    val items = changes.optJSONArray("items") ?: JSONArray()
                    readable.add("Selected professions: ${items.length()}")
                    for (j in 0 until items.length()) {
                        val item = items.optJSONObject(j) ?: continue
                        val id = item.optString("profession_id")
                        val name = professionNames[id] ?: "Profession"
                        val verification = item.optString("verification_status").ifBlank { "Not specified" }
                            .replace('_', ' ').replaceFirstChar { it.uppercase() }
                        readable.add("• $name — $verification")
                    }
                } else if (changes != null && requestType == "service_categories") {
                    val ids = changes.optJSONArray("category_ids") ?: JSONArray()
                    readable.add("Selected service categories: ${ids.length()}")
                } else if (changes != null && requestType == "company_profile") {
                    listOf("company_name", "full_name", "email", "phone", "service_city", "service_state", "service_zip_code",
                        "license_number", "license_state", "license_type").forEach { key ->
                        val v = changes.optString(key)
                        if (v.isNotBlank() && v != "null") readable.add("${key.replace('_', ' ').replaceFirstChar { it.uppercase() }}: $v")
                    }
                } else {
                    readable.add(requestType.replace('_', ' ').replaceFirstChar { it.uppercase() })
                }
                val adminNote = value("admin_note")
                if (adminNote.isNotBlank()) readable.add("Admin note: $adminNote")
                val summary = readable.take(3).joinToString(" • ")
                AdminRecord(value("id"), requestType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                    value("status").replace('_', ' ').replaceFirstChar { it.uppercase() },
                    summary, row.toString(2), readable.joinToString("\n"))
            }
            "Payments & Revenue" -> AdminRecord(value("id"), "Lead purchase", "Amount: $" + "%.2f".format((value("price_cents").toLongOrNull() ?: 0L) / 100.0),
                "Lead: " + value("lead_id") + " • Contractor: " + value("contractor_id"), row.toString(2))
            "Fraud Protection", "Refund Requests" -> AdminRecord(value("id"), value("reason").ifBlank { "Refund request" }, value("status"),
                listOf(value("details"), value("lead_id"), value("contractor_id"), value("admin_note")).filter { it.isNotBlank() }.joinToString(" • "), row.toString(2))
            "Maintenance Mode" -> AdminRecord(value("id"), if (row.optBoolean("maintenance_mode")) "Maintenance is ON" else "Maintenance is OFF", value("maintenance_message"),
                "Last updated: " + value("updated_at"), row.toString(2))
            else -> AdminRecord(value("id"), "Record", "", "", row.toString(2))
        }
        result.add(record)
    }
    return result
}

@Composable
private fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE) }
    var sound by remember { mutableStateOf(prefs.getBoolean("alerts_sound", true)) }
    var vibration by remember { mutableStateOf(prefs.getBoolean("alerts_vibration", true)) }
    var background by remember { mutableStateOf(prefs.getBoolean("alerts_background", true)) }
    var newRequests by remember { mutableStateOf(prefs.getBoolean("alerts_new_requests", true)) }
    var sales by remember { mutableStateOf(prefs.getBoolean("alerts_sales", true)) }
    var registrations by remember { mutableStateOf(prefs.getBoolean("alerts_registrations", true)) }
    var verifications by remember { mutableStateOf(prefs.getBoolean("alerts_verifications", true)) }
    BackHandler(onBack = onBack)
    fun save(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = onBack) { Text("‹ Back", color = ZelpxOrange) }
        Text("Notification Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Choose which ZELPX events should alert you and how alerts should behave.", color = Color(0xFF666666), fontSize = 13.sp)
        NotificationSettingRow("Sound", "Play a notification sound", sound) { sound = it; save("alerts_sound", it); (context as? ComponentActivity)?.createAdminNotificationChannel(forceUpdate = true) }
        NotificationSettingRow("Vibration", "Vibrate when an alert arrives", vibration) { vibration = it; save("alerts_vibration", it); (context as? ComponentActivity)?.createAdminNotificationChannel() }
        Divider()
        Text("Alert events", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        NotificationSettingRow("New customer requests", "A customer submits a new service request", newRequests) { newRequests = it; save("alerts_new_requests", it) }
        NotificationSettingRow("Lead sales", "A contractor purchases a lead", sales) { sales = it; save("alerts_sales", it) }
        NotificationSettingRow("Contractor registrations", "A new contractor account is registered", registrations) { registrations = it; save("alerts_registrations", it) }
        NotificationSettingRow("Verifications and approvals", "License checks and profile approvals need attention", verifications) { verifications = it; save("alerts_verifications", it) }
        Divider()
        Text("Background notifications", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        NotificationSettingRow("Allow background alerts", "Receive enabled alerts when the app is not open", background) { background = it; save("alerts_background", it) }
        Text("Background delivery requires Firebase Cloud Messaging and server-side event triggers. These preferences are saved in the app; remote delivery is not active until that connection is configured.", color = Color(0xFF777777), fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun NotificationSettingRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.Medium, color = Ink)
            Text(description, color = Color(0xFF777777), fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(label, color = Color(0xFF666666), fontSize = 12.sp)
            Text(value, color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun loadAdminMetrics(accessToken: String): AdminMetrics {
    val customers = fetchSupabaseCount("profiles", "role=eq.customer", accessToken)
    val contractors = fetchSupabaseCount("contractors", null, accessToken)
    val verifiedContractors = fetchSupabaseCount("contractors", "verification_status=eq.verified", accessToken)
    val pendingApprovals = fetchSupabaseCount("contractor_change_requests", "status=eq.pending", accessToken)
    val pendingCustomerRequests = fetchSupabaseCount("service_requests", "status=eq.new", accessToken)
    val leads = fetchSupabaseCount("leads", null, accessToken)
    val purchaseRows = fetchSupabaseRows("lead_purchases", "select=price_cents", accessToken)
    var revenue = 0L
    for (i in 0 until purchaseRows.length()) {
        revenue += purchaseRows.getJSONObject(i).optLong("price_cents", 0L)
    }
    return AdminMetrics(customers, contractors, verifiedContractors, pendingApprovals, pendingCustomerRequests, leads, purchaseRows.length(), revenue)
}

private fun fetchSupabaseCount(table: String, filter: String?, accessToken: String): Int {
    val query = buildString {
        append("select=id")
        if (!filter.isNullOrBlank()) append("&").append(filter)
    }
    val connection = URL("$SUPABASE_URL/rest/v1/$table?$query").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Prefer", "count=exact")
        connection.setRequestProperty("Range", "0-0")
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error("Dashboard query failed for $table (HTTP $status): $body")
        val contentRange = connection.getHeaderField("Content-Range")
        return contentRange?.substringAfter("/")?.toIntOrNull() ?: JSONArray(body).length()
    } finally {
        connection.disconnect()
    }
}

private fun fetchSupabaseRpcRows(functionName: String, payload: JSONObject, accessToken: String): JSONArray {
    val connection = URL("$SUPABASE_URL/rest/v1/rpc/$functionName").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error("Administrator request queue failed (HTTP $status): $body")
        return JSONArray(body)
    } finally {
        connection.disconnect()
    }
}

private fun fetchSupabaseRows(table: String, query: String, accessToken: String): JSONArray {
    val connection = URL("$SUPABASE_URL/rest/v1/$table?$query").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Accept", "application/json")
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (status !in 200..299) error("Dashboard query failed for $table (HTTP $status): $body")
        return JSONArray(body)
    } finally {
        connection.disconnect()
    }
}
