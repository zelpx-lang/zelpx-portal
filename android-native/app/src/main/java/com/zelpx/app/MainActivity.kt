package com.zelpx.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.net.Uri

private val Paper = Color(0xFFF7F4EE)
private val Ink = Color(0xFF171816)
private val Orange = Color(0xFFF36B38)
private val Muted = Color(0xFF6D6C65)
private val Line = Color(0xFFE8E1D6)

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.rgb(247,244,238)
        window.navigationBarColor = AndroidColor.rgb(247,244,238)
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { ZELPXHome(onCustomer = { openPortal("/customer") }, onContractor = { openPortal("/contractor") }, onBrowse = { openPortal("/browse-jobs") }) }
    }
    private fun openPortal(path: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://app.zelpx.com$path")))
    }
}

@Composable
private fun ZELPXHome(onCustomer: () -> Unit, onContractor: () -> Unit, onBrowse: () -> Unit) {
    Surface(color = Paper, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ZELPX", color = Ink, fontSize = 27.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Text("HOME SERVICES", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            HorizontalDivider(color = Line)
            Spacer(Modifier.height(28.dp))
            Surface(color = Color.White, shape = RoundedCornerShape(30.dp)) {
                Column(Modifier.padding(22.dp)) {
                    Surface(color = Color(0xFFFFEDE4), shape = RoundedCornerShape(30.dp)) {
                        Text("LOCAL HOME SERVICE MARKETPLACE", color = Color(0xFF9E4829), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp))
                    }
                    Spacer(Modifier.height(20.dp))
                    Text("Find trusted local pros.", color = Ink, fontSize = 39.sp, lineHeight = 42.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp)
                    Text("Get your home project moving with ZELPX.", color = Muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 13.dp))
                    Spacer(Modifier.height(22.dp))
                    Button(onClick = onBrowse, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                        Text("Explore services", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = onCustomer, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink)) {
                        Text("Customer sign in", fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(25.dp))
            Text("HOW ZELPX WORKS", color = Orange, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.6.sp)
            Text("A simpler way to get projects done.", color = Ink, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
            StepCard("01", "Describe your project", "Tell us what you need and where the work is located.")
            StepCard("02", "Connect with local pros", "Find professionals for the services you need.")
            StepCard("03", "Move forward with confidence", "Review your options and choose the right fit.")
            Spacer(Modifier.height(22.dp))
            Surface(color = Ink, shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(23.dp)) {
                    Text("ARE YOU A PROFESSIONAL?", color = Color(0xFFFFB18C), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
                    Text("Grow your business with ZELPX.", color = Color.White, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                    Text("Join the marketplace and connect with homeowners looking for your services.", color = Color(0xFFD1D0C8), fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 9.dp, bottom = 18.dp))
                    Button(onClick = onContractor, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                        Text("Contractor sign in / register", fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("ZELPX", color = Ink, fontWeight = FontWeight.Black, letterSpacing = 2.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Text("Find trusted local pros for your home projects.", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 28.dp))
        }
    }
}

@Composable
private fun StepCard(number: String, title: String, description: String) {
    Surface(color = Color(0xFFEEEBE3), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Column(Modifier.padding(18.dp)) {
            Text(number, color = Orange, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.3.sp)
            Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text(description, color = Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
