package com.zelpx.admin

import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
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
        setContent { AdminLoginScreen() }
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
    val scope = rememberCoroutineScope()

    fun refresh() {
        val token = accessToken ?: return
        scope.launch {
            loading = true
            errorText = ""
            try {
                metrics = withContext(Dispatchers.IO) { loadAdminMetrics(token) }
            } catch (e: Exception) {
                errorText = e.message ?: "Unable to load dashboard data."
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(accessToken) { refresh() }

    if (selectedSection != null) {
        AdminSectionScreen(title = selectedSection!!, accessToken = accessToken, onBack = { selectedSection = null })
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
                MetricCard("Total leads", m.leads.toString(), Modifier.weight(1f))
                MetricCard("Lead purchases", m.purchases.toString(), Modifier.weight(1f))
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
            "Customers" to "View and manage customer accounts",
            "Incoming Leads" to "Review and manage service requests",
            "Lead Pricing" to "View service categories and pricing setup",
            "Contractor Activity" to "Review contractor profile change requests",
            "Payments & Revenue" to "Review recorded lead purchases",
            "Fraud Protection" to "Review lead protection claims",
            "Maintenance Mode" to "View site maintenance settings"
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
                    Text("›", color = ZelpxOrange, fontSize = 25.sp)
                }
            }
        }
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
    }
}

private data class AdminRecord(val title: String, val subtitle: String, val details: String)

@Composable
private fun AdminSectionScreen(title: String, accessToken: String?, onBack: () -> Unit) {
    var records by remember { mutableStateOf<List<AdminRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf("") }

    LaunchedEffect(title, accessToken) {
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

    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back", color = ZelpxOrange) }
            Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
        Text("Live data from the ZELPX database", color = Color(0xFF666666), fontSize = 13.sp)
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ZelpxOrange)
            Text("Loading…", color = Color(0xFF666666))
        }
        if (errorText.isNotBlank()) {
            Text(errorText, color = Color(0xFFB3261E))
            Text("Check your connection and administrator database permissions.", color = Color(0xFF666666), fontSize = 12.sp)
        }
        if (!loading && errorText.isBlank() && records.isEmpty()) Text("No records found.", color = Color(0xFF666666))
        records.forEach { record ->
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(record.title, fontWeight = FontWeight.SemiBold, color = Ink)
                    if (record.subtitle.isNotBlank()) Text(record.subtitle, color = ZelpxOrange, fontSize = 13.sp)
                    if (record.details.isNotBlank()) Text(record.details, color = Color(0xFF666666), fontSize = 12.sp)
                }
            }
        }
    }
}

private fun loadAdminSection(title: String, accessToken: String): List<AdminRecord> {
    val config = when (title) {
        "Contractors" -> Triple("contractors", "select=company_name,email,contractor_phone,verification_status,service_city,service_state,service_zip_code,license_review_status", "created_at")
        "Customers" -> Triple("profiles", "select=full_name,phone,customer_city,customer_state,customer_zip_code,customer_account_status&role=eq.customer", "created_at")
        "Incoming Leads" -> Triple("leads", "select=service_category,zip_code,service_city,service_state,price_cents,status,urgency,created_at", "created_at")
        "Lead Pricing" -> Triple("service_categories", "select=name,slug,is_active,created_at", "created_at")
        "Contractor Activity" -> Triple("contractor_change_requests", "select=contractor_id,request_type,status,admin_note,created_at", "created_at")
        "Payments & Revenue" -> Triple("lead_purchases", "select=lead_id,contractor_id,price_cents,purchased_at", "purchased_at")
        "Fraud Protection" -> Triple("lead_protection_claims", "select=lead_id,contractor_id,reason,status,details,created_at", "created_at")
        "Maintenance Mode" -> Triple("site_settings", "select=maintenance_mode,maintenance_message,updated_at", "updated_at")
        else -> error("Unknown administration section.")
    }
    val rows = fetchSupabaseRows(config.first, config.second + "&order=" + config.third + ".desc&limit=50", accessToken)
    val result = ArrayList<AdminRecord>()
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        fun value(key: String): String = row.optString(key).takeUnless { it == "null" } ?: ""
        val record = when (title) {
            "Contractors" -> AdminRecord(
                value("company_name").ifBlank { "Contractor account" },
                listOf(value("email"), value("contractor_phone")).filter { it.isNotBlank() }.joinToString(" • "),
                listOf(value("verification_status"), value("service_city"), value("service_state"), value("service_zip_code"), "License: " + value("license_review_status")).filter { it.isNotBlank() }.joinToString(" • ")
            )
            "Customers" -> AdminRecord(
                value("full_name").ifBlank { "Customer account" },
                value("phone"),
                listOf(value("customer_city"), value("customer_state"), value("customer_zip_code"), value("customer_account_status")).filter { it.isNotBlank() }.joinToString(" • ")
            )
            "Incoming Leads" -> AdminRecord(
                value("service_category").ifBlank { "Service request" },
                listOf(value("service_city"), value("service_state"), value("zip_code")).filter { it.isNotBlank() }.joinToString(", "),
                listOf(value("status"), value("urgency"), if (value("price_cents").isNotBlank()) "$" + "%.2f".format((value("price_cents").toLongOrNull() ?: 0L) / 100.0) else "").filter { it.isNotBlank() }.joinToString(" • ")
            )
            "Lead Pricing" -> AdminRecord(value("name"), value("slug"), if (row.optBoolean("is_active")) "Active" else "Inactive")
            "Contractor Activity" -> AdminRecord(value("request_type").ifBlank { "Profile change request" }, value("status"), listOf(value("contractor_id"), value("admin_note")).filter { it.isNotBlank() }.joinToString(" • "))
            "Payments & Revenue" -> AdminRecord("Lead purchase", "Amount: $" + "%.2f".format((value("price_cents").toLongOrNull() ?: 0L) / 100.0), "Lead: " + value("lead_id") + " • Contractor: " + value("contractor_id"))
            "Fraud Protection" -> AdminRecord(value("reason").ifBlank { "Protection claim" }, value("status"), listOf(value("details"), value("lead_id"), value("contractor_id")).filter { it.isNotBlank() }.joinToString(" • "))
            "Maintenance Mode" -> AdminRecord(if (row.optBoolean("maintenance_mode")) "Maintenance is ON" else "Maintenance is OFF", value("maintenance_message"), "Last updated: " + value("updated_at"))
            else -> AdminRecord("Record", "", row.toString())
        }
        result.add(record)
    }
    return result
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
    val leads = fetchSupabaseCount("leads", null, accessToken)
    val purchaseRows = fetchSupabaseRows("lead_purchases", "select=price_cents", accessToken)
    var revenue = 0L
    for (i in 0 until purchaseRows.length()) {
        revenue += purchaseRows.getJSONObject(i).optLong("price_cents", 0L)
    }
    return AdminMetrics(customers, contractors, leads, purchaseRows.length(), revenue)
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
