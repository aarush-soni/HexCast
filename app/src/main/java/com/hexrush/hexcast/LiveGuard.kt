package com.hexrush.hexcast

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Hides private notifications from your stream by switching on Do Not Disturb
// (alarms only) while you are live, then puts it back exactly as it was.
object LiveGuard {
    private const val FILE = "hexcast_guard"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    fun enabled(c: Context): Boolean = prefs(c).getBoolean("dnd", false)

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("dnd", on).apply()
    }

    fun hasAccess(c: Context): Boolean = try {
        nm(c).isNotificationPolicyAccessGranted
    } catch (e: Throwable) {
        false
    }

    fun openAccessSettings(c: Context) {
        try {
            c.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Throwable) {
        }
    }

    fun begin(c: Context) {
        try {
            if (!enabled(c) || !hasAccess(c)) return
            val n = nm(c)
            val cur = n.currentInterruptionFilter
            if (cur == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return
            if (!prefs(c).contains("saved")) {
                prefs(c).edit().putInt("saved", cur).apply()
            }
            n.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        } catch (e: Throwable) {
        }
    }

    fun end(c: Context) {
        try {
            val saved = prefs(c).getInt("saved", -1)
            if (saved >= 0 && hasAccess(c)) nm(c).setInterruptionFilter(saved)
            prefs(c).edit().remove("saved").apply()
        } catch (e: Throwable) {
        }
    }

    // If the app was closed in the middle of a stream, put things back.
    fun restoreIfPending(c: Context) {
        if (CaptureState.recording) return
        end(c)
    }
}

@Composable
fun LiveGuardCard() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(LiveGuard.enabled(ctx)) }
    var access by remember { mutableStateOf(LiveGuard.hasAccess(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            access = LiveGuard.hasAccess(ctx)
            delay(1000)
        }
    }
    PanelCard {
        SectionLabel("While you are live")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Hide notifications from the stream", fontWeight = FontWeight.Bold)
                Text(
                    "Turns on Do Not Disturb (alarms only) while you stream, " +
                        "so private messages do not pop up on your stream. " +
                        "It goes back to normal when the stream ends.",
                    color = HxMuted, fontSize = 12.sp
                )
            }
            Switch(
                checked = on,
                onCheckedChange = {
                    on = it
                    LiveGuard.setEnabled(ctx, it)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = HxCrimson)
            )
        }
        if (on && !access) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Android needs your permission for this. Tap the button, " +
                    "find HexCast in the list and turn it on.",
                color = HxAmber, fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { LiveGuard.openAccessSettings(ctx) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = HxCrimson)
            ) { Text("ALLOW ACCESS") }
        }
    }
}
