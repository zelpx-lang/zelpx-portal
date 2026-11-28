package com.zelpx.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.HomeRepairService
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Paper = Color(0xFFF5F2EC)
private val Ink = Color(0xFF171816)
private val Orange = Color(0xFFF36B38)
private val Muted = Color(0xFF77746D)
private val Line = Color(0xFFE7E1D8)
private val White = Color(0xFFFFFFFF)

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.rgb(245,242,236)
        window.navigationBarColor = AndroidColor.rgb(245,242,236)
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Orange, background = Paper, surface = White, onSurface = Ink)) {
                ZELPXHome(
                    onCustomer = { openPortal("/customer") },
                    onContractor = { openPortal("/contractor") },
                    onBrowse = { openPortal("/browse-jobs") }
                )
            }
        }
    }
    private fun openPortal(path: String) {
        startActivity(Intent(this, PortalActivity::class.java).putExtra("path", path))
    }
}

@Composable
private fun ZELPXHome(onCustomer: () -> Unit, onContractor: () -> Unit, onBrowse: () -> Unit) {
    Surface(color = Paper, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Orange), contentAlignment = Alignment.Center) {
                        Text("Z", color = White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                    }
                    Column {
                        Text("ZELPX", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = 2.4.sp)
                        Text("HOME PROJECTS, MADE SIMPLE", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.05.sp)
                    }
                }
                Surface(color = White, shape = CircleShape, border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
                    Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Outlined.LocationOn, null, tint = Orange, modifier = Modifier.size(14.dp))
                        Text("LOCAL PROS", color = Ink, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .6.sp)
                    }
                }
            }

            HeroCard(onBrowse)
            Spacer(Modifier.height(22.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("YOUR PROJECT. YOUR CHOICE.", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.35.sp)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Outlined.Shield, null, tint = Muted, modifier = Modifier.size(15.dp))
                Text(" Built for confidence", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
            Text("How would you like to use ZELPX?", color = Ink, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))

            AudienceCard(
                eyebrow = "FOR HOMEOWNERS",
                title = "I need a pro",
                description = "Tell us about your project and connect with professionals.",
                action = "Continue as customer",
                icon = { Icon(Icons.Outlined.HomeRepairService, null, tint = Orange, modifier = Modifier.size(23.dp)) },
                onClick = onCustomer,
                dark = false
            )
            Spacer(Modifier.height(11.dp))
            AudienceCard(
                eyebrow = "FOR SERVICE PROFESSIONALS",
                title = "I’m a contractor",
                description = "Find new opportunities and grow your business with ZELPX.",
                action = "Sign in or create account",
                icon = { Icon(Icons.Outlined.Build, null, tint = Color(0xFFFFB18C), modifier = Modifier.size(23.dp)) },
                onClick = onContractor,
                dark = true
            )

            Spacer(Modifier.height(27.dp))
            Text("A BETTER WAY TO GET IT DONE", color = Orange, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
            Text("From idea to done.", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp, bottom = 14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BenefitCard("01", "Post your project", "Share what needs to be done.", Modifier.weight(1f))
                BenefitCard("02", "Meet local pros", "Explore the right service options.", Modifier.weight(1f))
                BenefitCard("03", "Choose with confidence", "Move forward on your terms.", Modifier.weight(1f))
            }

            Spacer(Modifier.height(24.dp))
            Surface(color = Color(0xFFFFE9DE), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(White), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Search, null, tint = Orange, modifier = Modifier.size(21.dp))
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Explore home services", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("Browse the services available on ZELPX", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    IconButton(onClick = onBrowse) {
                        Icon(Icons.Outlined.ArrowForward, "Explore services", tint = Orange)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Star, null, tint = Orange, modifier = Modifier.size(13.dp))
                Text("  ZELPX  ·  LOCAL CONNECTIONS, BETTER PROJECTS", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = .65.sp)
            }
            Text("Find trusted local pros for your home projects.", color = Muted, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 28.dp))
        }
    }
}

@Composable
private fun HeroCard(onBrowse: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF24231F), Color(0xFF493126), Color(0xFF9A492D))))
    ) {
        Box(Modifier.size(190.dp).align(Alignment.TopEnd).offset(x = 55.dp, y = (-55).dp).clip(CircleShape).background(Color(0x22FFFFFF)))
        Box(Modifier.size(125.dp).align(Alignment.BottomEnd).offset(x = 24.dp, y = 35.dp).clip(CircleShape).background(Color(0x22F36B38)))
        Column(Modifier.padding(horizontal = 23.dp, vertical = 25.dp)) {
            Surface(color = Color(0x24FFFFFF), shape = CircleShape) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFFFFB18C)))
                    Text("  THE LOCAL HOME SERVICE MARKETPLACE", color = Color(0xFFFFD5C2), fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .85.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text("Make your next\\nhome project happen.", color = White, fontSize = 34.sp, lineHeight = 37.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.2).sp)
            Text("Discover local professionals for the work that matters at home.", color = Color(0xFFE7DCD4), fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onBrowse,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                contentPadding = PaddingValues(horizontal = 17.dp, vertical = 13.dp)
            ) {
                Text("Explore services", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Outlined.ArrowForward, null, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun AudienceCard(
    eyebrow: String,
    title: String,
    description: String,
    action: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    dark: Boolean
) {
    val bg = if (dark) Ink else White
    val primary = if (dark) White else Ink
    val secondary = if (dark) Color(0xFFC9C5BE) else Muted
    Surface(color = bg, shape = RoundedCornerShape(22.dp), border = if (dark) null else androidx.compose.foundation.BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(43.dp).clip(RoundedCornerShape(14.dp)).background(if (dark) Color(0xFF3B302B) else Color(0xFFFFEEE6)), contentAlignment = Alignment.Center) { icon() }
                Spacer(Modifier.width(11.dp))
                Column {
                    Text(eyebrow, color = if (dark) Color(0xFFFFB18C) else Orange, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.05.sp)
                    Text(title, color = primary, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Text(description, color = secondary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 12.dp, bottom = 15.dp))
            Button(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (dark) Orange else Ink, contentColor = White)
            ) {
                Text(action, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.ArrowForward, null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun BenefitCard(number: String, title: String, description: String, modifier: Modifier = Modifier) {
    Surface(color = Color(0xFFECE8E0), shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Column(Modifier.padding(11.dp)) {
            Text(number, color = Orange, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text(title, color = Ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text(description, color = Muted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 5.dp))
        }
    }
}
