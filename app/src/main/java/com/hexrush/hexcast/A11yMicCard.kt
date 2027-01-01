package com.hexrush.hexcast

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun A11yMicCard() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(HexA11yService.isEnabled(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            on = HexA11yService.isEnabled(ctx)
            delay(1000)
        }
    }
    PanelCard {
        SectionLabel("Mic during game voice chat (experimental)")
        Spacer(Modifier.height(10.dp))
        Text(
            if (on) "Status: ON. The HexCast bubble is now drawn as accessibility UI."
            else "Status: off",
            fontWeight = FontWeight.Bold,
            color = if (on) HxGreen else HxMuted
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Games like BGMI and Free Fire can grab the microphone for their own " +
                "voice chat, so your stream hears silence. Android lets an " +
                "accessibility service keep recording in that case when its " +
                "window is on top. HexCast uses it only for the bubble. It does " +
                "not read your screen or what you type.",
            color = HxMuted, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "This is a test. It may not work with your game or phone, and " +
                "your teammates' voices from the game will most likely not " +
                "reach the stream. Turn it on, go live, talk in the game's " +
                "voice chat and watch the mic meter on the bubble.",
            color = HxAmber, fontSize = 12.sp
        )
        if (!on) {
            if (Build.VERSION.SDK_INT >= 33) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "First: open App info, tap the three dots (top right) and " +
                        "choose \"Allow restricted settings\". Android blocks " +
                        "this switch for apps installed outside the Play Store.",
                    color = HxMuted, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { HexA11yService.openAppInfo(ctx) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("OPEN APP INFO") }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { HexA11yService.openSettings(ctx) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = HxCrimson)
            ) { Text("OPEN ACCESSIBILITY SETTINGS") }
        } else {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { HexA11yService.openSettings(ctx) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("TURN OFF IN ACCESSIBILITY SETTINGS") }
        }
    }
}
