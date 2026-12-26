package com.hexrush.hexcast

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Studio, audio mixer: pick which microphone feeds the stream.
@Composable
fun MicSourcePicker() {
    val context = LocalContext.current
    var choice by remember { mutableStateOf(MicSource.choice(context)) }
    // Bumped whenever a headset or Bluetooth device is plugged or removed.
    var devices by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE)
            as AudioManager
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(
                added: Array<out AudioDeviceInfo>?
            ) {
                devices += 1
            }

            override fun onAudioDevicesRemoved(
                removed: Array<out AudioDeviceInfo>?
            ) {
                devices += 1
            }
        }
        am.registerAudioDeviceCallback(cb, null)
        onDispose { am.unregisterAudioDeviceCallback(cb) }
    }

    val btPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        note = if (granted) null
        else "Bluetooth permission was denied, so the Bluetooth mic can't " +
            "be used."
    }

    fun pick(v: String) {
        choice = v
        MicSource.setChoice(context, v)
        note = null
        if (v == MicSource.BLUETOOTH && Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    Text(
        "MIC INPUT", color = HxMuted, fontSize = 12.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 2.sp
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (opt in listOf(
            MicSource.AUTO, MicSource.PHONE, MicSource.WIRED, MicSource.BLUETOOTH
        )) {
            val sel = choice == opt
            // reading `devices` makes this refresh when something is plugged in
            val ready = devices >= 0 && MicSource.isAvailable(context, opt)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (sel) HxCrimson.copy(alpha = 0.16f) else HxPanel2
                    )
                    .border(
                        1.dp,
                        if (sel) HxCrimson else HxLine,
                        RoundedCornerShape(14.dp)
                    )
                    .clickable { pick(opt) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    MicSource.label(opt),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (sel) HxCrimson else androidx.compose.ui.graphics.Color.White,
                    textAlign = TextAlign.Center
                )
                Text(
                    if (opt == MicSource.AUTO) "default"
                    else if (ready) "connected" else "not found",
                    fontSize = 10.sp,
                    color = if (opt != MicSource.AUTO && ready) HxGreen
                    else HxMuted
                )
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    val missing = choice != MicSource.AUTO &&
        devices >= 0 && !MicSource.isAvailable(context, choice)
    Text(
        if (missing)
            "${MicSource.label(choice)} mic isn't connected right now, so " +
                "automatic will be used."
        else "Applies the next time you go live. Bluetooth mics sound " +
            "lower quality, and phones may switch game volume to call " +
            "volume while one is in use.",
        color = HxMuted,
        fontSize = 10.sp
    )
    val n = note
    if (n != null) Text(n, color = HxAmber, fontSize = 11.sp)
    Spacer(Modifier.height(12.dp))
}
