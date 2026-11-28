package com.zelpx.contractor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ZelpxOrange = Color(0xFFF07828)
private val Ink = Color(0xFF202124)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ZelpxApp() }
    }
}

@Composable
private fun ZelpxApp() {
    MaterialTheme(colorScheme = lightColorScheme(primary = ZelpxOrange, onPrimary = Color.White)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFFFFBF7)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start
            ) {
                Text("ZELPX", color = ZelpxOrange, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Text("ZELPX Contractor", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Manage leads and grow your business.", color = Color(0xFF626262), fontSize = 16.sp)
                Spacer(Modifier.height(28.dp))
                Text("Native Android foundation", color = ZelpxOrange, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text("This starter screen will be connected to the existing ZELPX account and services in the next development stage.", color = Color(0xFF626262))
            }
        }
    }
}
