package com.hexrush.hexcast

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private class PfRow(val label: String, val value: String, val color: Color)

private fun pfBattery(c: Context): PfRow {
    return try {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        if (pct < 0) {
            PfRow("Battery", "unknown", HxMuted)
        } else {
            val col = when {
                charging || pct >= 50 -> HxGreen
                pct >= 20 -> HxAmber
                else -> HxCrimson
            }
            PfRow("Battery", "$pct%" + if (charging) " (charging)" else "", col)
        }
    } catch (e: Throwable) {
        PfRow("Battery", "unknown", HxMuted)
    }
}

private fun pfNetwork(c: Context): PfRow {
    return try {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> PfRow("Internet", "not connected", HxCrimson)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                PfRow("Internet", "Wi-Fi", HxGreen)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                PfRow("Internet", "mobile data (uses a lot)", HxAmber)
            else -> PfRow("Internet", "connected", HxGreen)
        }
    } catch (e: Throwable) {
        PfRow("Internet", "unknown", HxMuted)
    }
}

// A quick health check shown at the top of Studio.
@Composable
fun PreflightCard() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            tick++
        }
    }
    val rows = remember(tick) {
        val overlay = Settings.canDrawOverlays(ctx)
        val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hide = LiveGuard.enabled(ctx)
        listOf(
            pfBattery(ctx),
            pfNetwork(ctx),
            PfRow(
                "Floating bubble",
                if (overlay) "allowed" else "not allowed (needed to control the stream)",
                if (overlay) HxGreen else HxAmber
            ),
            PfRow(
                "Microphone",
                if (mic) "allowed" else "will ask when you go live",
                if (mic) HxGreen else HxAmber
            ),
            PfRow(
                "Hide notifications",
                when {
                    !hide -> "off (turn on in Settings)"
                    LiveGuard.hasAccess(ctx) -> "on"
                    else -> "needs permission (Settings)"
                },
                when {
                    !hide -> HxMuted
                    LiveGuard.hasAccess(ctx) -> HxGreen
                    else -> HxAmber
                }
            )
        )
    }
    PanelCard {
        SectionLabel("Before you go live")
        Spacer(Modifier.height(8.dp))
        for (r in rows) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(r.color))
                Spacer(Modifier.width(10.dp))
                Text(r.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(r.value, color = r.color, fontSize = 12.sp)
            }
        }
    }
}
