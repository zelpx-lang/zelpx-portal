package com.zelpx.admin

import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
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
                            Text("Сохранить вход на этом устройстве", fontWeight = FontWeight.Medium, color = Ink)
                            Text("В следующий раз вход будет автоматическим", fontSize = 12.sp, color = Color(0xFF666666))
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
                    Spacer(Modifier.height(20.dp))
                    Text("Supabase authenticated this account and its profiles.role is admin.", color = Color(0xFF626262))
                    Spacer(Modifier.height(20.dp))
                    OutlinedButton(
                        onClick = {
                            clearSavedSession(context)
                            signedIn = false
                            rememberDevice = false
                            message = "You have been signed out."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sign out") }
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
