package com.zelpx.contractor

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
private const val PREFS = "zelpx_contractor_secure_session"
private const val KEY_ALIAS = "zelpx_contractor_refresh_token_key"
private const val REQUIRED_ROLE = "contractor"
private val ZelpxOrange = Color(0xFFF07828)
private val Ink = Color(0xFF202124)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LoginScreen() }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4101)
        }
    }
}

@Composable
private fun LoginScreen() {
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
            val token = runCatching { readSecureToken(context) }.getOrNull()
            if (!token.isNullOrBlank()) {
                busy = true
                message = "Restoring your secure session…"
                try {
                    val session = withContext(Dispatchers.IO) { authRequest("token?grant_type=refresh_token", JSONObject().put("refresh_token", token)) }
                    val role = withContext(Dispatchers.IO) { verifyRole(session.userId, session.accessToken) }
                    if (role == REQUIRED_ROLE) {
                        writeSecureToken(context, session.refreshToken)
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
                Text(if (signedIn) "Contractor access verified" else "Contractor sign in", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(if (signedIn) "Your account is signed in." else "Sign in to manage your leads and business.", color = Color(0xFF626262))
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
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                                            authRequest("token?grant_type=password", JSONObject().put("email", email.trim()).put("password", password))
                                        }
                                        val role = withContext(Dispatchers.IO) { verifyRole(session.userId, session.accessToken) }
                                        if (role != REQUIRED_ROLE) error("This account does not have contractor access.")
                                        if (rememberDevice) {
                                            writeSecureToken(context, session.refreshToken)
                                        } else {
                                            clearSavedSession(context)
                                        }
                                        registerZelpxFcmToken(context, session.accessToken)
                        signedIn = true
                                        password = ""
                                        message = "Account access verified."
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

private data class AuthSession(val userId: String, val accessToken: String, val refreshToken: String)

private fun authRequest(path: String, payload: JSONObject): AuthSession {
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
        if (status !in 200..299) error(json.optString("msg", json.optString("message", "Authentication failed. Please check your credentials.")))
        return AuthSession(
            userId = json.getJSONObject("user").getString("id"),
            accessToken = json.getString("access_token"),
            refreshToken = json.getString("refresh_token")
        )
    } finally {
        connection.disconnect()
    }
}

private fun verifyRole(userId: String, accessToken: String): String {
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
        if (status !in 200..299) error("Could not verify account permissions (HTTP $status).")
        val rows = JSONArray(body)
        if (rows.length() == 0) return ""
        return rows.getJSONObject(0).optString("role")
    } finally {
        connection.disconnect()
    }
}

private fun sessionKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setRandomizedEncryptionRequired(true).build())
    return generator.generateKey()
}

private fun writeSecureToken(context: android.content.Context, token: String) {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, sessionKey())
    val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
        .putString("refresh_token_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        .putString("refresh_token_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        .putBoolean("remember_device", true).apply()
}

private fun readSecureToken(context: android.content.Context): String? {
    val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    val data = prefs.getString("refresh_token_ciphertext", null) ?: return null
    val iv = prefs.getString("refresh_token_iv", null) ?: return null
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, sessionKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
    return String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
}

private fun clearSavedSession(context: android.content.Context) {
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().clear().apply()
}
