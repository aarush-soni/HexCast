package com.hexrush.hexcast

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val CapCrimson = Color(0xFFE51E46)
private val CapMuted = Color(0xFF9999A5)

// What to start. url == null means "just record the screen".
class CaptureRequest(
    val url: String?,
    val key: String?,
    val saveCopy: Boolean,
    val overlay: Boolean,
    // true = stream only to the switched-on destinations (Twitch, Kick...)
    val fromDestinations: Boolean = false,
    // Runs if the permission popups are refused or cannot start.
    val onCancelled: () -> Unit = {}
)

// Handles the microphone, notification and screen-capture permission
// popups in order, then starts the capture service. Used by the Studio
// card and by "GO LIVE" on scheduled streams.
@Composable
fun rememberCaptureStarter(
    streamPrefs: StreamPrefs
): (CaptureRequest) -> Unit {
    val context = LocalContext.current
    val pending = remember { mutableStateOf<CaptureRequest?>(null) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val req = pending.value
        pending.value = null
        val data = result.data
        if (req != null) {
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val dests = streamPrefs.enabledDestinations()
                val first = if (req.fromDestinations) dests.firstOrNull()
                else null
                CaptureService.start(
                    context,
                    result.resultCode,
                    data,
                    streamPrefs.vertical,
                    streamPrefs.resolution,
                    streamPrefs.fps,
                    req.overlay && Settings.canDrawOverlays(context),
                    false,
                    context.checkSelfPermission(
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED,
                    first?.url ?: req.url,
                    first?.key ?: req.key,
                    req.saveCopy,
                    when {
                        first != null -> dests.drop(1)
                        req.url != null -> dests
                        else -> emptyList()
                    },
                    first?.name
                        ?: (if (LiveSession.busy) "YouTube" else "Main stream")
                )
            } else {
                CaptureState.message = "Capture permission was cancelled."
                req.onCancelled()
            }
        }
    }

    fun launchProjection() {
        val mpm = context.getSystemService(
            android.content.Context.MEDIA_PROJECTION_SERVICE
        ) as MediaProjectionManager

        val intent: Intent = if (Build.VERSION.SDK_INT >= 34) {
            val config =
                if (streamPrefs.captureMode == "screen")
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                else
                    MediaProjectionConfig.createConfigForUserChoice()
            mpm.createScreenCaptureIntent(config)
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Capture works either way; the notification is just easier to see.
        launchProjection()
    }

    fun afterAudioPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchProjection()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            CaptureState.message =
                "Microphone permission denied. Capturing without sound."
        }
        afterAudioPermission()
    }

    return { req ->
        if (req.overlay && !Settings.canDrawOverlays(context)) {
            CaptureState.message =
                "Grant the overlay permission first, or turn the " +
                    "overlay test off."
            req.onCancelled()
        } else {
            pending.value = req
            CaptureState.message = null
            if (context.checkSelfPermission(
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                audioPermissionLauncher.launch(
                    Manifest.permission.RECORD_AUDIO
                )
            } else {
                afterAudioPermission()
            }
        }
    }
}

// Studio card: go live with a pasted server address and key, or just
// record the screen to a video file.
@Composable
fun CaptureCard(streamPrefs: StreamPrefs) {
    val context = LocalContext.current

    val showOverlay = streamPrefs.showOverlay
    var overlayGranted by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }

    val startCapture = rememberCaptureStarter(streamPrefs)

    val recording = CaptureState.recording
    val locked = recording || LiveSession.busy
    val message = CaptureState.message

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayGranted = Settings.canDrawOverlays(context)
    }

    fun goLive() {
        val url = streamPrefs.rtmpUrl.trim()
        val key = streamPrefs.rtmpKey.trim()

        // Nothing typed: stream to the switched-on destinations
        // (Twitch, Kick or any saved address). YouTube is optional.
        if (url.isEmpty() && key.isEmpty()) {
            if (streamPrefs.enabledDestinations().isEmpty()) {
                CaptureState.message =
                    "Choose where to stream first: connect Twitch or " +
                        "Kick in Settings and switch it on below, or " +
                        "paste a stream address. For YouTube, use the " +
                        "Schedule tab."
                return
            }
            startCapture(
                CaptureRequest(
                    url = "",
                    key = "",
                    saveCopy = false,
                    overlay = showOverlay,
                    fromDestinations = true
                )
            )
            return
        }

        try {
            RtmpPublisher(url, key)
        } catch (e: IllegalArgumentException) {
            CaptureState.message = e.message
            return
        }

        // Clear the boxes now. If the popups are refused, put them back.
        streamPrefs.updateRtmpUrl("")
        streamPrefs.updateRtmpKey("")

        startCapture(
            CaptureRequest(
                url = url,
                key = key,
                saveCopy = false,
                overlay = showOverlay,
                onCancelled = {
                    streamPrefs.updateRtmpUrl(url)
                    streamPrefs.updateRtmpKey(key)
                }
            )
        )
    }

    PanelCard {
        Text("GO LIVE", color = CapCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Share your screen and sound live. Switch on where to stream " +
                "(Twitch, Kick...) in \"Where to stream\" below, then tap " +
                "GO LIVE. YouTube streams start from the Schedule tab.",
            color = CapMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(12.dp))

        Text("CAPTURE", color = CapMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = streamPrefs.captureMode == "screen",
                    onClick = { streamPrefs.updateCaptureMode("screen") },
                    enabled = !locked
                )
                Text("Entire screen", fontSize = 12.sp)
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = streamPrefs.captureMode == "app",
                    onClick = { streamPrefs.updateCaptureMode("app") },
                    enabled = !locked
                )
                Text("One app", fontSize = 12.sp)
            }
        }
        if (streamPrefs.captureMode == "app") {
            Text(
                "In Android's popup, choose \"A single app\", then pick " +
                    "your game.",
                color = CapMuted,
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(8.dp))
        Text("ORIENTATION", color = CapMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = !streamPrefs.vertical,
                    onClick = { streamPrefs.updateVertical(false) },
                    enabled = !locked
                )
                Text("Horizontal 16:9", fontSize = 12.sp)
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = streamPrefs.vertical,
                    onClick = { streamPrefs.updateVertical(true) },
                    enabled = !locked
                )
                Text("Vertical 9:16", fontSize = 12.sp)
            }
        }
        Text(
            "Hold your phone the same way as the setting (sideways for " +
                "horizontal). If they don't match, you'll see black bars.",
            color = CapMuted,
            fontSize = 11.sp
        )

        Spacer(Modifier.height(12.dp))
        Text("OVERLAY", color = CapMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = showOverlay,
                onCheckedChange = { streamPrefs.updateShowOverlay(it) },
                enabled = !locked
            )
            Text("  Show overlay (chat, viewers, controls)", fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Overlay opacity: ${(CaptureState.overlayOpacity * 100).toInt()}%",
            color = CapMuted,
            fontSize = 12.sp
        )
        Slider(
            value = CaptureState.overlayOpacity,
            onValueChange = { streamPrefs.updateOverlayOpacity(it) },
            valueRange = 0.2f..0.8f
        )
        Text(
            "Also adjustable from the overlay itself. It stays at 80% " +
                "or less so touches can pass through to your game.",
            color = CapMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "\"One app\" mode never records the overlay. \"Entire screen\" " +
                "mode records everything, including the overlay.",
            color = CapMuted,
            fontSize = 11.sp
        )

        if (showOverlay && !overlayGranted) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    overlayPermissionLauncher.launch(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + context.packageName)
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("GRANT OVERLAY PERMISSION")
            }
            Text(
                "Allow \"Display over other apps\" for HexCast, then come back.",
                color = CapMuted,
                fontSize = 11.sp
            )
        }

        if (LiveSession.armed != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Set these up, then press GO LIVE at the top of this page.",
                color = CapMuted,
                fontSize = 11.sp
            )
        }

        if (LiveSession.armed == null) {
        Spacer(Modifier.height(14.dp))
        Text("OTHER STREAM ADDRESS (OPTIONAL)", color = CapMuted)
        Spacer(Modifier.height(4.dp))
        Text(
            "Leave these empty to stream to the places switched on below. " +
                "Or paste any server address and stream key to stream " +
                "there instead. They clear when you press GO LIVE.",
            color = CapMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = streamPrefs.rtmpUrl,
            onValueChange = { streamPrefs.updateRtmpUrl(it) },
            label = { Text("Server address (rtmp://...)") },
            singleLine = true,
            enabled = !locked,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = streamPrefs.rtmpKey,
            onValueChange = { streamPrefs.updateRtmpKey(it) },
            label = { Text("Stream key") },
            singleLine = true,
            enabled = !locked,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(14.dp))
        if (recording) {
            Button(
                onClick = { CaptureService.stop(context) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CapCrimson
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    "END STREAM",
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            Button(
                onClick = { goLive() },
                enabled = !locked,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CapCrimson
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("GO LIVE", fontWeight = FontWeight.Bold)
            }

        }

        }

        val stats = CaptureState.stats
        if (stats != null) {
            Spacer(Modifier.height(8.dp))
            Text(stats, color = CapCrimson, fontSize = 12.sp,
                fontWeight = FontWeight.Bold)
        }

        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = CapMuted, fontSize = 12.sp)
        }
    }
}

// One mixer channel: label, mute, volume (0-200%) and a live level meter.
@Composable
fun AudioChannelRow(
    label: String,
    volume: Float,
    onVolume: (Float) -> Unit,
    muted: Boolean,
    onMuted: (Boolean) -> Unit,
    level: Float
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Text("Mute ", color = CapMuted, fontSize = 12.sp)
        Switch(checked = muted, onCheckedChange = onMuted)
    }
    Slider(
        value = volume,
        onValueChange = onVolume,
        valueRange = 0f..2f
    )
    Text(
        if (muted) "Muted" else "${(volume * 100).toInt()}%",
        color = CapMuted,
        fontSize = 12.sp
    )
    Spacer(Modifier.height(6.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(Color(0xFF2A2A33), RoundedCornerShape(3.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(level.coerceIn(0.01f, 1f))
                .height(6.dp)
                .background(CapCrimson, RoundedCornerShape(3.dp))
        )
    }
}

// Shows the progress of a scheduled stream going live, with the controls
// that make sense at each step. Used on the Schedule and Studio tabs.
@Composable
fun LiveStatusCard(scheduler: StreamScheduler) {
    val context = LocalContext.current
    if (!LiveSession.busy && LiveSession.message == null) return

    PanelCard {
        Text("LIVE ON YOUTUBE", color = CapCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        if (LiveSession.busy) {
            Text(LiveSession.title, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                when (LiveSession.phase) {
                    "preparing" -> "Getting your stream key from YouTube..."
                    "connecting" -> "Starting the capture..."
                    "waiting" ->
                        LiveSession.detail
                            ?: "Streaming. YouTube has not gone public yet."
                    "live" -> "YOU ARE LIVE"
                    else -> "Ending the broadcast..."
                },
                color = if (LiveSession.phase == "live") CapCrimson
                else CapMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            val liveStats = CaptureState.stats
            if (liveStats != null) {
                Spacer(Modifier.height(4.dp))
                Text(liveStats, color = CapMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            if (LiveSession.phase == "preparing") {
                OutlinedButton(
                    onClick = { scheduler.cancelLive("Cancelled.") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CANCEL")
                }
            } else if (LiveSession.phase != "ending") {
                if (LiveSession.phase == "waiting" &&
                    !LiveSession.attempting
                ) {
                    OutlinedButton(
                        onClick = { scheduler.retryGoLive() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("TRY AGAIN TO GO PUBLIC")
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Button(
                    onClick = { CaptureService.stop(context) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CapCrimson
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("END STREAM", fontWeight = FontWeight.Bold)
                }
            }
        }
        val liveMessage = LiveSession.message
        if (liveMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(liveMessage, color = CapMuted, fontSize = 12.sp)
            if (!LiveSession.busy) {
                TextButton(onClick = { LiveSession.message = null }) {
                    Text("OK", color = CapCrimson)
                }
            }
        }
    }
}

// The "ready to go live" card on the Studio tab for a scheduled stream.
@Composable
fun ArmedStreamCard(
    stream: ScheduledStream,
    scheduler: StreamScheduler,
    streamPrefs: StreamPrefs,
    startCapture: (CaptureRequest) -> Unit
) {
    PanelCard {
        Text("READY TO GO LIVE", color = CapCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(stream.title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Set capture, orientation, quality and your audio mixer below. " +
                "Audio, mute and the overlay can still be changed while " +
                "live; quality, frame rate, orientation and capture mode " +
                "are locked once you start.",
            color = CapMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                scheduler.startLive(stream, streamPrefs.latency) { url, key ->
                    startCapture(
                        CaptureRequest(
                            url = url,
                            key = key,
                            saveCopy = false,
                            overlay = streamPrefs.showOverlay,
                            onCancelled = {
                                scheduler.cancelLive(
                                    "Capture did not start."
                                )
                            }
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = CapCrimson),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("GO LIVE", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(
            onClick = { LiveSession.armed = null },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("CANCEL")
        }
        Spacer(Modifier.height(6.dp))
    }
}


// Extra places to send the stream (Twitch, Kick, any RTMP server), saved
// on this phone. Switched-on ones receive every live stream you start.
@Composable
fun MultistreamCard(
    streamPrefs: StreamPrefs,
    title: String = "MULTISTREAM"
) {
    val locked = CaptureState.recording || LiveSession.busy
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        StreamReport.load(context)
    }
    var twBusy by remember { mutableStateOf(false) }
    var twLink by remember { mutableStateOf<String?>(null) }
    var twCode by remember { mutableStateOf<String?>(null) }
    var twMsg by remember { mutableStateOf<String?>(null) }
    val twCancel = remember {
        java.util.concurrent.atomic.AtomicBoolean(false)
    }

    fun openTwitchPage(link: String) {
        val uri = Uri.parse(link)
        try {
            // Chrome first, so the Twitch app does not grab the link.
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .setPackage("com.android.chrome")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, uri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e2: Exception) {
                twMsg = "Could not open the browser. Open this link " +
                    "yourself: $link"
            }
        }
    }

    PanelCard {
        Text(title, color = CapCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Send your live stream to more places at the same time. " +
                "Destinations that are switched on get every live stream " +
                "you start (including scheduled YouTube streams). Each " +
                "extra destination uses more upload data, so make sure " +
                "your internet can handle it.",
            color = CapMuted,
            fontSize = 11.sp
        )

        // ----- Connect Twitch -----
        Spacer(Modifier.height(12.dp))
        Text("TWITCH", color = CapMuted)
        val login = streamPrefs.twitchLogin
        if (login != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Connected as $login",
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp
                )
                TextButton(
                    onClick = {
                        streamPrefs.disconnectTwitch()
                        twMsg = null
                    },
                    enabled = !locked
                ) { Text("Disconnect") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.twitchSyncSchedule,
                    onCheckedChange = { streamPrefs.updateTwitchSyncSchedule(it) }
                )
                Text("  Add scheduled streams to my Twitch schedule",
                    fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.twitchSyncTitle,
                    onCheckedChange = { streamPrefs.updateTwitchSyncTitle(it) }
                )
                Text("  Use the stream's title on Twitch when I go live",
                    fontSize = 13.sp)
            }
            val tn = streamPrefs.twitchNote
            if (tn != null) {
                Text(tn, color = CapMuted, fontSize = 12.sp)
            }
            Text(
                "Twitch cannot take a description or thumbnail from " +
                    "HexCast, only the title and a schedule entry. " +
                    "If these fail, press Disconnect and connect again.",
                color = CapMuted,
                fontSize = 11.sp
            )
            Text(
                "Your stream key was fetched automatically. If you reset " +
                    "your key on Twitch, or your stats stop loading, press " +
                    "Disconnect and connect again.",
                color = CapMuted,
                fontSize = 11.sp
            )
        } else if (twBusy) {
            val code = twCode
            val link = twLink
            if (code == null || link == null) {
                Text("Asking Twitch...", color = CapMuted, fontSize = 12.sp)
            } else {
                Text(
                    "Approve HexCast on Twitch, then come back here. " +
                        "Your code is $code (it is already filled in on " +
                        "the page).",
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { openTwitchPage(link) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CapCrimson
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text("OPEN TWITCH", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            twCancel.set(true)
                            twBusy = false
                            twCode = null
                            twLink = null
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Cancel", fontSize = 12.sp) }
                }
            }
        } else {
            Button(
                onClick = {
                    twCancel.set(false)
                    twBusy = true
                    twCode = null
                    twLink = null
                    twMsg = null
                    TwitchConnect.connect(
                        twCancel,
                        onCode = { link, code ->
                            twLink = link
                            twCode = code
                            openTwitchPage(link)
                        },
                        onDone = { res, err ->
                            twBusy = false
                            twCode = null
                            twLink = null
                            if (err == null && res != null) {
                                streamPrefs.saveTwitch(res)
                                TwitchDash.refresh(streamPrefs)
                                twMsg = null
                            } else {
                                twMsg = err
                            }
                        }
                    )
                },
                enabled = !locked,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CapCrimson
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text("CONNECT TWITCH") }
        }
        val tm = twMsg
        if (tm != null) {
            Spacer(Modifier.height(6.dp))
            Text(tm, color = CapMuted, fontSize = 12.sp)
        }

        streamPrefs.destinations.forEachIndexed { i, d ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = d.enabled,
                    onCheckedChange = {
                        streamPrefs.setDestinationEnabled(i, it)
                    },
                    enabled = !locked
                )
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(d.name, fontWeight = FontWeight.Bold,
                        fontSize = 14.sp)
                    Text(
                        d.url.substringAfter("://").substringBefore("/"),
                        color = CapMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
                TextButton(
                    onClick = {
                        note = "Testing ${d.name}..."
                        StreamReport.test(d) { note = it }
                    },
                    enabled = !locked
                ) { Text("Test") }
                TextButton(
                    onClick = { streamPrefs.removeDestination(i) },
                    enabled = !locked
                ) { Text("Remove") }
            }
        }

        // ----- Connect Kick (your own Kick app) -----
        Spacer(Modifier.height(14.dp))
        Text("KICK", color = CapMuted)
        val kickLogin = streamPrefs.kickLogin
        var kId by remember { mutableStateOf(streamPrefs.kickClientId) }
        var kSecret by remember { mutableStateOf(streamPrefs.kickClientSecret) }
        var kBusy by remember { mutableStateOf(false) }
        var kAdv by remember { mutableStateOf(false) }
        var kMsg by remember { mutableStateOf<String?>(null) }
        val kCancel = remember {
            java.util.concurrent.atomic.AtomicBoolean(false)
        }
        if (kickLogin != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Connected as $kickLogin",
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp
                )
                TextButton(
                    onClick = { streamPrefs.disconnectKick() },
                    enabled = !locked
                ) { Text("Disconnect") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = streamPrefs.kickSyncTitle,
                    onCheckedChange = { streamPrefs.updateKickSyncTitle(it) }
                )
                Text("  Use the stream's title on Kick when I go live",
                    fontSize = 13.sp)
            }
            val kn = streamPrefs.kickNote
            if (kn != null) Text(kn, color = CapMuted, fontSize = 12.sp)
            Text(
                if (streamPrefs.kickChatroomId.isNotBlank())
                    "Kick chat is ready (room ${streamPrefs.kickChatroomId})."
                else "Kick chat room not found yet. Wait a few seconds, " +
                    "or enter it below.",
                color = CapMuted,
                fontSize = 11.sp
            )
            var roomText by remember {
                mutableStateOf(streamPrefs.kickChatroomId)
            }
            if (streamPrefs.kickChatroomId.isBlank()) {
                Text(
                    "To find it yourself: in Chrome open kick.com/api/v2/" +
                        "channels/" + streamPrefs.kickSlug +
                        " and look for \"chatroom\":{\"id\": followed by " +
                        "a number.",
                    color = CapMuted,
                    fontSize = 11.sp
                )
                OutlinedTextField(
                    value = roomText,
                    onValueChange = {
                        roomText = it
                        streamPrefs.updateKickChatroom(it)
                    },
                    label = { Text("Kick chat room number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                "Your Kick stream address and key were fetched " +
                    "automatically. Switch Kick on or off in Studio.",
                color = CapMuted,
                fontSize = 11.sp
            )
        } else {
            Text(
                "Easiest: use \"Add another destination\" below and paste " +
                    "your Kick stream address and key from kick.com " +
                    "(Dashboard > Stream). Advanced: connect Kick " +
                    "automatically (also gives chat, viewers and title " +
                    "sync). That needs your own free Kick developer app.",
                color = CapMuted,
                fontSize = 11.sp
            )
            TextButton(onClick = { kAdv = !kAdv }) {
                Text(if (kAdv) "HIDE ADVANCED" else "SHOW ADVANCED (AUTO-CONNECT)")
            }
            if (kAdv) {
            Text(
                "On kick.com -> Settings -> Developer, create an app with " +
                    "the redirect URL " + KickConnect.REDIRECT +
                    " and tick: Read stream key, Read channel " +
                    "information, Update channel information. Paste its " +
                    "Client ID and Client Secret here. They stay on this " +
                    "phone only.",
                color = CapMuted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = kId,
                onValueChange = { kId = it },
                label = { Text("Kick Client ID") },
                singleLine = true,
                enabled = !locked && !kBusy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = kSecret,
                onValueChange = { kSecret = it },
                label = { Text("Kick Client Secret") },
                singleLine = true,
                enabled = !locked && !kBusy,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            if (kBusy) {
                Text(
                    "Approve HexCast on Kick, then come back here.",
                    fontSize = 13.sp
                )
                OutlinedButton(
                    onClick = {
                        kCancel.set(true)
                        kBusy = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Cancel") }
            } else {
                Button(
                    onClick = {
                        streamPrefs.updateKickApp(kId, kSecret)
                        if (kId.isBlank() || kSecret.isBlank()) {
                            kMsg = "Enter the Client ID and Client Secret."
                        } else {
                            kCancel.set(false)
                            kBusy = true
                            kMsg = null
                            KickConnect.connect(
                                kId.trim(), kSecret.trim(), kCancel,
                                onUrl = { u ->
                                    try {
                                        context.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse(u)
                                            )
                                                .setPackage("com.android.chrome")
                                                .addFlags(
                                                    Intent.FLAG_ACTIVITY_NEW_TASK
                                                )
                                        )
                                    } catch (e: Exception) {
                                        try {
                                            context.startActivity(
                                                Intent(
                                                    Intent.ACTION_VIEW,
                                                    Uri.parse(u)
                                                ).addFlags(
                                                    Intent.FLAG_ACTIVITY_NEW_TASK
                                                )
                                            )
                                        } catch (e2: Exception) {
                                            kMsg = "Could not open the browser."
                                        }
                                    }
                                },
                                onDone = { res, err ->
                                    kBusy = false
                                    if (res != null && err == null) {
                                        streamPrefs.saveKick(res)
                                        kMsg = null
                                        if (res.slug.isNotEmpty()) {
                                            KickChat.lookupChatroom(
                                                context, res.slug
                                            ) { id ->
                                                if (id != null) {
                                                    streamPrefs
                                                        .updateKickChatroom(id)
                                                }
                                            }
                                        }
                                    } else {
                                        kMsg = err
                                    }
                                }
                            )
                        }
                    },
                    enabled = !locked,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CapCrimson
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("CONNECT KICK") }
            }
            val km = kMsg
            if (km != null) {
                Spacer(Modifier.height(6.dp))
                Text(km, color = CapMuted, fontSize = 12.sp)
            }
            }
        }

        if (StreamReport.text.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("LAST STREAM", color = CapMuted)
            Text(StreamReport.text, fontSize = 12.sp)
        }

        Spacer(Modifier.height(14.dp))
        Text("ADD ANOTHER DESTINATION (KICK OR ANY OTHER SERVICE)", color = CapMuted)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    name = "Twitch"
                    url = "rtmp://live.twitch.tv/app"
                },
                modifier = Modifier.weight(1f)
            ) { Text("Twitch", fontSize = 12.sp) }
            OutlinedButton(
                onClick = {
                    name = "Kick"
                    url = ""
                    note = "Kick: copy the Stream URL (starts with " +
                        "rtmps://) and the Stream Key from your Kick " +
                        "dashboard."
                },
                modifier = Modifier.weight(1f)
            ) { Text("Kick", fontSize = 12.sp) }
            OutlinedButton(
                onClick = { name = ""; url = "" },
                modifier = Modifier.weight(1f)
            ) { Text("Other", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            singleLine = true,
            enabled = !locked,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Server address (rtmp:// or rtmps://)") },
            singleLine = true,
            enabled = !locked,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("Stream key") },
            singleLine = true,
            enabled = !locked,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val err = streamPrefs.addDestination(name, url, key)
                if (err == null) {
                    name = ""; url = ""; key = ""
                    note = "Added. It is switched on for your next stream."
                } else {
                    note = err
                }
            },
            enabled = !locked,
            colors = ButtonDefaults.buttonColors(containerColor = CapCrimson),
            modifier = Modifier.fillMaxWidth()
        ) { Text("ADD DESTINATION") }

        val n = note
        if (n != null) {
            Spacer(Modifier.height(8.dp))
            Text(n, color = CapMuted, fontSize = 12.sp)
        }
    }
}


// Studio: switch saved destinations on or off for the next stream.
@Composable
fun DestinationSwitches(streamPrefs: StreamPrefs) {
    val locked = CaptureState.recording || LiveSession.busy
    PanelCard {
        Text("WHERE TO STREAM", color = CapCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        if (streamPrefs.destinations.isEmpty()) {
            Text(
                "Nothing here yet. Connect Twitch or Kick in Settings (or add " +
                    "another stream address) and it will show up here.",
                color = CapMuted,
                fontSize = 11.sp
            )
        } else {
            Text(
                "Your next stream goes to everything switched on. YouTube " +
                    "streams you start from the Schedule tab also go to " +
                    "these. Add or remove places in Settings.",
                color = CapMuted,
                fontSize = 11.sp
            )
            streamPrefs.destinations.forEachIndexed { i, d ->
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = d.enabled,
                        onCheckedChange = {
                            streamPrefs.setDestinationEnabled(i, it)
                        },
                        enabled = !locked
                    )
                    Text("  " + d.name, fontSize = 14.sp)
                }
            }
        }
    }
}
