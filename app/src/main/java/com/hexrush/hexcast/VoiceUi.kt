package com.hexrush.hexcast

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hexrush.hexcast.voice.PeerInfo
import com.hexrush.hexcast.voice.ServerConfig
import com.hexrush.hexcast.voice.VoiceAudio
import com.hexrush.hexcast.voice.VoiceService
import com.hexrush.hexcast.voice.VoiceState
import java.security.SecureRandom

private fun vcNewCode(): String {
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val r = SecureRandom()
    return (1..6).map { chars[r.nextInt(chars.length)] }.joinToString("")
}

private fun vcHasMic(c: Context) =
    c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

// The Voice tab: talk to friends while you stream. Friends can use HexCast
// or the small HexVoice app. Their voices also go into your stream mix.
@Composable
fun VoiceScreen() {
    val ctx = LocalContext.current
    val prefs = remember {
        ctx.getSharedPreferences("hexcast_voice", Context.MODE_PRIVATE)
    }
    var name by remember { mutableStateOf(prefs.getString("name", "") ?: "") }
    var code by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }

    fun start(room: String) {
        val n = name.trim().ifEmpty { "Player" }
        prefs.edit().putString("name", n).apply()
        VoiceService.join(ctx, room, n)
    }

    val perms = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val room = pending
        pending = null
        if (room != null) {
            if (vcHasMic(ctx)) start(room)
            else VoiceState.error = "Voice chat needs the microphone permission."
        }
    }

    fun join(room: String) {
        VoiceState.error = null
        if (ServerConfig.BASE == "SERVER_NOT_SET") {
            VoiceState.error = "This build has no voice server address."
            return
        }
        if (vcHasMic(ctx)) {
            start(room)
        } else {
            pending = room
            val list = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) {
                list.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            perms.launch(list.toTypedArray())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageTitle("Voice", "Talk to friends while you stream.")
        if (VoiceState.inRoom) {
            VcRoom()
        } else {
            VcHome(
                name = name,
                onName = { name = it.take(24) },
                code = code,
                onCode = {
                    code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(12)
                },
                onCreate = { join(vcNewCode()) },
                onJoin = { join(code) }
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun VcHome(
    name: String,
    onName: (String) -> Unit,
    code: String,
    onCode: (String) -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit
) {
    PanelCard {
        SectionLabel("Your name")
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = name, onValueChange = onName, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text("What should friends call you?") }
        )
    }
    PanelCard {
        Text("Start a room", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            "You get a code. Friends enter it in HexCast or in the free " +
                "HexVoice app to join you.",
            color = HxMuted, fontSize = 13.sp
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onCreate,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = HxCrimson),
            shape = RoundedCornerShape(14.dp)
        ) { Text("CREATE ROOM", fontWeight = FontWeight.Black) }
    }
    PanelCard {
        Text("Join a room", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = code, onValueChange = onCode, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text("Room code") }
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onJoin,
            enabled = code.length >= 6,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)
        ) { Text("JOIN", fontWeight = FontWeight.Bold) }
    }
    val err = VoiceState.error
    if (err != null) Text(err, color = HxCrimson, fontSize = 13.sp)
    Text(
        "Use headphones. Without them your friends' voices come out of " +
            "the speaker and your microphone sends them back as an echo.",
        color = HxMuted, fontSize = 12.sp
    )
}

@Composable
private fun VcRoom() {
    val ctx = LocalContext.current
    PanelCard {
        SectionLabel("Room code")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                VoiceState.room, fontSize = 36.sp, fontWeight = FontWeight.Black,
                color = HxCrimson, modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE)
                        as ClipboardManager
                    cm.setPrimaryClip(
                        ClipData.newPlainText("Voice room", VoiceState.room)
                    )
                },
                shape = RoundedCornerShape(12.dp)
            ) { Text("COPY") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(HxGreen))
            Spacer(Modifier.width(8.dp))
            Text(VoiceState.status, color = HxMuted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                val owner = Updater.REPO.substringBefore('/')
                val text = "Join my voice room: ${VoiceState.room}\n" +
                    "Use the free HexVoice app: " +
                    "https://github.com/$owner/HexVoice/releases/latest"
                ctx.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, text),
                        "Invite friends"
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().height(46.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF26262F)),
            shape = RoundedCornerShape(12.dp)
        ) { Text("INVITE FRIENDS", fontWeight = FontWeight.Bold) }
    }

    PanelCard {
        SectionLabel("In the room")
        Spacer(Modifier.height(10.dp))
        VcPerson("You", VoiceState.mySpeaking, VoiceState.myMuted, "", null)
        for (p in VoiceState.peers) {
            Spacer(Modifier.height(12.dp))
            VcPerson(p.name, p.speaking, p.muted, p.state, p)
        }
        if (VoiceState.peers.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Waiting for friends to join...", color = HxMuted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "The sliders change how loud each friend is for YOU. How loud " +
                "friends are on the stream is set below.",
            color = HxMuted, fontSize = 11.sp
        )
    }

    PanelCard {
        SectionLabel("On your stream")
        Spacer(Modifier.height(8.dp))
        AudioChannelRow(
            label = "Friends (voice chat)",
            volume = CaptureState.friendsVolume,
            onVolume = { CaptureState.friendsVolume = it },
            muted = CaptureState.friendsMuted,
            onMuted = { CaptureState.friendsMuted = it },
            level = CaptureState.friendsLevel
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Your viewers hear your friends at this volume. Your own " +
                "voice reaches the stream and your friends through the " +
                "same microphone. You can also change this while live from " +
                "the bubble's Audio tab.",
            color = HxMuted, fontSize = 11.sp
        )
    }

    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Push to talk", fontWeight = FontWeight.Bold)
                Text(
                    "Friends hear you only while you hold the button. " +
                        "This does not change your stream microphone.",
                    color = HxMuted, fontSize = 12.sp
                )
            }
            Switch(
                checked = VoiceState.ptt,
                onCheckedChange = {
                    VoiceState.ptt = it
                    VoiceService.client?.setMuted(it)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = HxCrimson)
            )
        }
        if (VoiceState.ptt) {
            Spacer(Modifier.height(12.dp))
            VcTalkButton()
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!VoiceState.ptt) {
            Button(
                onClick = { VoiceService.client?.setMuted(!VoiceState.myMuted) },
                modifier = Modifier.weight(1f).height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor =
                        if (VoiceState.myMuted) HxCrimson else Color(0xFF1F3A2B),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    if (VoiceState.myMuted) "MIC OFF" else "MIC ON",
                    fontWeight = FontWeight.Black
                )
            }
        }
        OutlinedButton(
            onClick = { VoiceAudio.setSpeaker(ctx, !VoiceState.speaker) },
            modifier = Modifier.weight(1f).height(54.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(
                if (VoiceState.speaker) "SPEAKER" else "HEADSET",
                fontWeight = FontWeight.Bold
            )
        }
    }
    Text(
        "MIC OFF mutes you for friends only. To mute yourself on the " +
            "stream use the Microphone switch in Studio.",
        color = HxMuted, fontSize = 11.sp
    )
    Button(
        onClick = { VoiceService.requestLeave(ctx) },
        modifier = Modifier.fillMaxWidth().height(50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = HxCrimson),
        shape = RoundedCornerShape(16.dp)
    ) { Text("LEAVE ROOM", fontWeight = FontWeight.Black) }
}

@Composable
private fun VcTalkButton() {
    val haptic = LocalHapticFeedback.current
    val talking = !VoiceState.myMuted
    val bg by animateColorAsState(
        if (talking) HxGreen else Color(0xFF26262F), tween(120), label = "ptt"
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(76.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        VoiceService.client?.setMuted(false)
                        tryAwaitRelease()
                        VoiceService.client?.setMuted(true)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (talking) "TALKING..." else "HOLD TO TALK",
            fontWeight = FontWeight.Black, fontSize = 18.sp,
            color = if (talking) Color.Black else Color.White,
            textAlign = TextAlign.Center
        )
    }
}

private val VcColors = listOf(
    Color(0xFFE51E46), Color(0xFF3B82F6), Color(0xFF8B5CF6),
    Color(0xFFF59E0B), Color(0xFF10B981), Color(0xFFEC4899)
)

@Composable
private fun VcPerson(
    name: String,
    speaking: Boolean,
    muted: Boolean,
    state: String,
    peer: PeerInfo?
) {
    val ring by animateColorAsState(
        if (speaking && !muted) HxGreen else Color.Transparent,
        tween(150), label = "ring"
    )
    val c = VcColors[(name.hashCode() and 0x7fffffff) % VcColors.size]
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(54.dp)
                    .border(3.dp, ring, CircleShape)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(c.copy(alpha = if (muted) 0.35f else 1f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    name.trim().take(1).uppercase().ifEmpty { "?" },
                    fontWeight = FontWeight.Black, fontSize = 18.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                val note = when {
                    muted -> "mic off"
                    speaking -> "speaking"
                    state == "connected" || state.isEmpty() -> ""
                    else -> state
                }
                if (note.isNotEmpty()) {
                    Text(
                        note,
                        color = if (note == "speaking") HxGreen else HxMuted,
                        fontSize = 12.sp
                    )
                }
            }
            if (peer != null) {
                Text("${(peer.volume * 100).toInt()}%", color = HxMuted, fontSize = 12.sp)
            }
        }
        if (peer != null) {
            Slider(
                value = peer.volume,
                onValueChange = { VoiceService.client?.setVolume(peer.id, it) },
                valueRange = 0f..2f,
                colors = SliderDefaults.colors(
                    thumbColor = HxCrimson, activeTrackColor = HxCrimson
                )
            )
        }
    }
}
