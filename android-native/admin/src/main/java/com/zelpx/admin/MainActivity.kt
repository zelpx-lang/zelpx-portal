package com.zelpx.admin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val SUPABASE_URL = "https://zsrnjkndgbchfxibxiyd.supabase.co"
private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"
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
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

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
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            if (email.isBlank() || password.isBlank()) {
                                message = "Enter your email and password."
                            } else {
                                scope.launch {
                                    busy = true
                                    message = ""
                                    try {
                                        val identity = withContext(Dispatchers.IO) {
                                            signInWithSupabase(email.trim(), password)
                                        }
                                        val role = withContext(Dispatchers.IO) {
                                            verifyAdminRole(identity.first, identity.second)
                                        }
                                        if (role != "admin") error("This account does not have administrator access.")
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
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text("Sign in", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text(message, color = if (signedIn) Color(0xFF247A43) else Color(0xFFB3261E))
                }
                if (signedIn) {
                    Spacer(Modifier.height(20.dp))
                    Text("Supabase authenticated this account and its profiles.role is admin.", color = Color(0xFF626262))
                }
            }
        }
    }
}

private fun signInWithSupabase(email: String, password: String): Pair<String, String> {
    val connection = (URL("$SUPABASE_URL/auth/v1/token?grant_type=password").openConnection() as HttpURLConnection)
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.doOutput = true
        connection.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        val payload = JSONObject().put("email", email).put("password", password).toString()
        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        if (status !in 200..299) {
            val detail = json.optString("msg", json.optString("message", "Email or password is incorrect."))
            error(detail)
        }
        val userId = json.getJSONObject("user").getString("id")
        val accessToken = json.getString("access_token")
        return userId to accessToken
    } finally {
        connection.disconnect()
    }
}

private fun verifyAdminRole(userId: String, accessToken: String): String {
    val connection = (URL("$SUPABASE_URL/rest/v1/profiles?select=role&id=eq.$userId").openConnection() as HttpURLConnection)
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
