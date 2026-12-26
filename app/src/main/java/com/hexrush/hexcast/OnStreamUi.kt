package com.hexrush.hexcast

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

private val OsCrimson = Color(0xFFE51E46)
private val OsMuted = Color(0xFF9999A5)

@Composable
private fun ToggleRow(
    title: String,
    on: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = on, onCheckedChange = onChange)
        Text("  $title", fontSize = 14.sp)
    }
}

// The same shapes as the video renderer uses, for the preview.
private fun previewShape(p: Int, place: Int): Shape {
    val shape = OnStream.shape(p, place)
    if (shape == 0) {
        val pct = (OnStream.radius(p, place) * 50f).toInt().coerceIn(0, 50)
        return RoundedCornerShape(pct)
    }
    if (shape == 1 || shape == 2) return RoundedCornerShape(50)
    val pts = ShapeKit.polygon(shape) ?: return RoundedCornerShape(8.dp)
    return GenericShape { size, _ ->
        moveTo(pts[0] * size.width, pts[1] * size.height)
        var k = 2
        while (k < pts.size) {
            lineTo(pts[k] * size.width, pts[k + 1] * size.height)
            k += 2
        }
        close()
    }
}

private val swatches = listOf(
    0xFFFFFF, 0x000000, 0xE51E46, 0x9146FF, 0x53FC18,
    0x2979FF, 0xFFD600, 0xFF9100, 0xFF4081, 0x607D8B
)

@Composable
private fun ColorPicker(title: String, color: Int, onPick: (Int) -> Unit) {
    var hex by remember(color) {
        mutableStateOf(String.format("%06X", color and 0xFFFFFF))
    }
    Text(title, color = OsMuted, fontSize = 11.sp)
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (c in swatches) {
            val argb = 0xFF000000.toInt() or c
            Box(
                Modifier
                    .size(28.dp)
                    .background(Color(argb), RoundedCornerShape(14.dp))
                    .border(
                        if ((color and 0xFFFFFF) == c) 3.dp else 1.dp,
                        if ((color and 0xFFFFFF) == c) OsCrimson else OsMuted,
                        RoundedCornerShape(14.dp)
                    )
                    .clickable { onPick(argb) }
            )
        }
        OutlinedTextField(
            value = hex,
            onValueChange = { t ->
                val clean = t.uppercase().filter { it in "0123456789ABCDEF" }
                    .take(6)
                hex = clean
                if (clean.length == 6) {
                    onPick(0xFF000000.toInt() or clean.toInt(16))
                }
            },
            label = { Text("#hex", fontSize = 10.sp) },
            singleLine = true,
            modifier = Modifier.width(110.dp)
        )
    }
}

private fun shapeIcon(i: Int): String = when (i) {
    0 -> "▢ ROUNDED"
    1 -> "⬭ PILL"
    2 -> "● OVAL"
    3 -> "⬡ HEXAGON"
    4 -> "◆ DIAMOND"
    5 -> "★ STAR"
    else -> "♥ HEART"
}

// Look of one item: shape, roundness, stretch, colours, border.
@Composable
private fun StyleEditor(p: Int, place: Int) {
    val textBox = place == OnStream.P_CHAT || place == OnStream.P_INFO
    val shapeCount = if (textBox) 2 else 7
    Text("Shape", color = OsMuted, fontSize = 11.sp)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        for (i in 0 until shapeCount) {
            val sel = OnStream.shape(p, place) == i
            TextButton(onClick = { OnStream.updateShape(p, place, i) }) {
                Text(
                    shapeIcon(i),
                    fontSize = 12.sp,
                    color = if (sel) OsCrimson else OsMuted,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
    if (OnStream.shape(p, place) == 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Corners", color = OsMuted, fontSize = 11.sp,
                modifier = Modifier.width(64.dp))
            Slider(
                value = OnStream.radius(p, place),
                onValueChange = { OnStream.updateRadius(p, place, it) },
                modifier = Modifier.weight(1f)
            )
        }
    }
    if (place == OnStream.P_MARK) {
        val auto = place == OnStream.P_MARK &&
            OnStream.aspect(p, place) < 0.2f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (auto) "Stretch (auto)" else "Stretch",
                color = OsMuted, fontSize = 11.sp,
                modifier = Modifier.width(88.dp)
            )
            Slider(
                value = OnStream.aspect(p, place).coerceIn(0f, 3f),
                onValueChange = { OnStream.updateAspect(p, place, it) },
                valueRange = (if (place == OnStream.P_MARK) 0f else 0.4f)..3f,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            "Width compared with height: 1.0 is square, higher is wider." +
                (if (place == OnStream.P_MARK) " Far left = the picture's own shape." else ""),
            color = OsMuted, fontSize = 10.sp
        )
    }
    run {
        ColorPicker("Background colour", OnStream.bgColor(p, place)) {
            OnStream.updateBgColor(p, place, it)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Opacity", color = OsMuted, fontSize = 11.sp,
                modifier = Modifier.width(64.dp))
            Slider(
                value = OnStream.bgAlpha(p, place),
                onValueChange = { OnStream.updateBgAlpha(p, place, it) },
                modifier = Modifier.weight(1f)
            )
        }
    }
    ColorPicker("Border colour", OnStream.bdColor(p, place)) {
        OnStream.updateBdColor(p, place, it)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Border", color = OsMuted, fontSize = 11.sp,
            modifier = Modifier.width(64.dp))
        Slider(
            value = OnStream.bdWidth(p, place),
            onValueChange = { OnStream.updateBdWidth(p, place, it) },
            valueRange = 0f..16f,
            modifier = Modifier.weight(1f)
        )
    }
}

// A picture of your video with the chosen items on it. Drag an item to move
// it; the sliders under it change the size. The renderer uses the same
// maths, so what you see here is where it lands on the stream.
@Composable
private fun PlacementPreview(p: Int, portrait: Boolean) {
    data class Chip(
        val place: Int,
        val label: String,
        val color: Color,
        val w: Float,
        val h: Float,
        val shape: Shape
    )

    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val avail = maxWidth.value
        val pw = if (portrait) avail * 0.5f else avail
        val ph = if (portrait) pw * 16f / 9f else pw * 9f / 16f
        val base = min(pw, ph) / 720f
        val m = 0.028f * min(pw, ph)

        val chips = ArrayList<Chip>()
        if (p == OnStream.STREAM && OnStream.flag(p, OnStream.K_CHAT)) {
            val sz = OnStream.size(p, OnStream.P_CHAT)
            val cw = min(
                pw * 0.95f,
                (if (portrait) pw * 0.72f else pw * 0.36f) * sz
            )
            chips.add(
                Chip(OnStream.P_CHAT, "CHAT", Color(0xFF7E57C2),
                    if (OnStream.chatW(p) > 0f) pw * OnStream.chatW(p)
                    else min(pw * 0.95f, cw * OnStream.aspect(p, OnStream.P_CHAT)
                        .coerceAtLeast(0.3f)),
                    if (OnStream.chatH(p) > 0f) ph * OnStream.chatH(p)
                    else min(ph * 0.6f, 170f * base * sz),
                    previewShape(p, OnStream.P_CHAT))
            )
        }
        val infoOn = OnStream.flag(p, OnStream.K_TIMER) ||
            (p == OnStream.STREAM && OnStream.flag(p, OnStream.K_VIEWERS))
        if (infoOn) {
            val sz = OnStream.size(p, OnStream.P_INFO)
            chips.add(
                Chip(OnStream.P_INFO, "TIMER", OsCrimson,
                    260f * base * sz, 48f * base * sz,
                    previewShape(p, OnStream.P_INFO))
            )
        }
        if (OnStream.flag(p, OnStream.K_MARK)) {
            val sz = OnStream.size(p, OnStream.P_MARK)
            val asp = OnStream.aspect(p, OnStream.P_MARK)
            val mh = 90f * base * sz
            chips.add(
                Chip(OnStream.P_MARK, "LOGO", Color(0xFF607D8B),
                    if (asp > 0.2f) mh * asp else mh * 1.8f, mh,
                    previewShape(p, OnStream.P_MARK))
            )
        }
        Box(
            Modifier
                .width(pw.dp)
                .height(ph.dp)
                .background(Color(0xFF0D0D12), RoundedCornerShape(8.dp))
                .border(1.dp, OsMuted, RoundedCornerShape(8.dp))
        ) {
            Text(
                "your screen",
                color = OsMuted,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.Center)
            )
            for (chip in chips) {
                val fx = OnStream.posX(p, chip.place)
                val fy = OnStream.posY(p, chip.place)
                val x = m + fx * (pw - chip.w - 2 * m).coerceAtLeast(0f)
                val y = m + fy * (ph - chip.h - 2 * m).coerceAtLeast(0f)
                Box(
                    Modifier
                        .offset(x.dp, y.dp)
                        .size(chip.w.dp, chip.h.dp)
                        .background(chip.color.copy(alpha = 0.75f), chip.shape)
                        .border(1.dp, Color.White, chip.shape)
                        .pointerInput(chip.place, p) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val freeX =
                                    (pw - chip.w - 2 * m).coerceAtLeast(1f)
                                val freeY =
                                    (ph - chip.h - 2 * m).coerceAtLeast(1f)
                                OnStream.updatePos(
                                    p, chip.place,
                                    OnStream.posX(p, chip.place) +
                                        drag.x / density / freeX,
                                    OnStream.posY(p, chip.place) +
                                        drag.y / density / freeY
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(chip.label, color = Color.White, fontSize = 10.sp,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SizeRow(label: String, p: Int, place: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = OsMuted, fontSize = 11.sp,
            modifier = Modifier.width(64.dp))
        Slider(
            value = OnStream.size(p, place),
            onValueChange = { OnStream.updateSize(p, place, it) },
            valueRange = 0.4f..2.5f,
            modifier = Modifier.weight(1f)
        )
    }
}

// Chat box width and height, each on its own. Auto = as before (width from
// the size, height as tall as the messages).
@Composable
private fun ChatBoxRows(p: Int) {
    val cw = OnStream.chatW(p)
    val ch = OnStream.chatH(p)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Box width", color = OsMuted, fontSize = 11.sp,
            modifier = Modifier.width(64.dp))
        Slider(
            value = if (cw > 0f) cw else 0.4f,
            onValueChange = { OnStream.updateChatW(p, it) },
            valueRange = 0.15f..0.95f,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { OnStream.updateChatW(p, 0f) }) {
            Text(
                "AUTO", fontSize = 11.sp,
                color = if (cw <= 0f) OsCrimson else OsMuted
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Box height", color = OsMuted, fontSize = 11.sp,
            modifier = Modifier.width(64.dp))
        Slider(
            value = if (ch > 0f) ch else 0.3f,
            onValueChange = { OnStream.updateChatH(p, it) },
            valueRange = 0.1f..0.95f,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { OnStream.updateChatH(p, 0f) }) {
            Text(
                "AUTO", fontSize = 11.sp,
                color = if (ch <= 0f) OsCrimson else OsMuted
            )
        }
    }
    Text(
        "Tall and narrow works too: raise the height, lower the width. " +
            "AUTO sizes the box to the messages.",
        color = OsMuted, fontSize = 10.sp
    )
}

// Studio: choose what is drawn onto the video, where, and how big. One set
// for live streams and another for screen recordings.
@Composable
fun OnStreamCard() {
    val context = LocalContext.current
    OnStream.init(context)
    var note by remember { mutableStateOf<String?>(null) }
    var portrait by remember { mutableStateOf(false) }
    var styleTarget by remember { mutableStateOf(OnStream.P_CHAT) }
    val p = OnStream.STREAM

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            note = if (OnStream.saveMark(context, uri)) "Logo saved."
            else "Could not use that picture."
        }
    }
    PanelCard {
        Text("ON-VIDEO OVERLAYS", color = OsCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Things drawn onto the video itself, so viewers see them. " +
                "You can also switch items on and off from the in-game " +
                "overlay.",
            color = OsMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(6.dp))
        if (p == OnStream.STREAM) {
            ToggleRow("Chat box (YouTube + Twitch + Kick)",
                OnStream.flag(p, OnStream.K_CHAT)) {
                OnStream.updateFlag(p, OnStream.K_CHAT, it)
            }
        }
        ToggleRow("Timer", OnStream.flag(p, OnStream.K_TIMER)) {
            OnStream.updateFlag(p, OnStream.K_TIMER, it)
        }
        if (p == OnStream.STREAM) {
            ToggleRow("Viewer count", OnStream.flag(p, OnStream.K_VIEWERS)) {
                OnStream.updateFlag(p, OnStream.K_VIEWERS, it)
            }
        }
        ToggleRow("Channel name / logo", OnStream.flag(p, OnStream.K_MARK)) {
            OnStream.updateFlag(p, OnStream.K_MARK, it)
        }
        if (OnStream.flag(p, OnStream.K_MARK)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pick.launch("image/*") }) {
                    Text(
                        if (OnStream.markPath == null) "CHOOSE LOGO"
                        else "CHANGE LOGO",
                        fontSize = 11.sp
                    )
                }
                if (OnStream.markPath != null) {
                    OutlinedButton(onClick = { OnStream.clearMark() }) {
                        Text("USE NAME", fontSize = 11.sp)
                    }
                }
            }
            Text(
                if (OnStream.markPath == null)
                    "Showing your channel name (set it in Settings)."
                else "Showing your logo.",
                color = OsMuted,
                fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Drag items to place them", color = OsMuted,
                fontSize = 11.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { portrait = !portrait }) {
                Text(
                    if (portrait) "PREVIEW: PORTRAIT" else "PREVIEW: LANDSCAPE",
                    fontSize = 10.sp
                )
            }
        }
        PlacementPreview(p, portrait)
        Spacer(Modifier.height(6.dp))
        if (p == OnStream.STREAM && OnStream.flag(p, OnStream.K_CHAT)) {
            SizeRow("Text size", p, OnStream.P_CHAT)
            ChatBoxRows(p)
        }
        val infoShown = OnStream.flag(p, OnStream.K_TIMER) ||
            (p == OnStream.STREAM && OnStream.flag(p, OnStream.K_VIEWERS))
        if (infoShown) SizeRow("Timer size", p, OnStream.P_INFO)
        if (OnStream.flag(p, OnStream.K_MARK)) {
            SizeRow("Logo size", p, OnStream.P_MARK)
        }

        // ----- shape and colours -----
        val styled = ArrayList<Pair<Int, String>>()
        if (p == OnStream.STREAM && OnStream.flag(p, OnStream.K_CHAT)) {
            styled.add(Pair(OnStream.P_CHAT, "CHAT"))
        }
        if (infoShown) styled.add(Pair(OnStream.P_INFO, "TIMER"))
        if (OnStream.flag(p, OnStream.K_MARK)) {
            styled.add(Pair(OnStream.P_MARK, "LOGO"))
        }
        if (styled.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("SHAPE & COLOURS", color = OsCrimson,
                fontWeight = FontWeight.Bold, fontSize = 12.sp)
            if (styled.none { it.first == styleTarget }) {
                styleTarget = styled[0].first
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for ((place, name) in styled) {
                    TextButton(onClick = { styleTarget = place }) {
                        Text(
                            name,
                            color = if (styleTarget == place) OsCrimson
                            else OsMuted,
                            fontWeight = if (styleTarget == place)
                                FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
            StyleEditor(p, styleTarget)
        }

        val n = note
        if (n != null) Text(n, color = OsMuted, fontSize = 11.sp)
        Text(
            "Items also show over the screensaver. They need the " +
                "screensaver engine, so they are not available if your " +
                "phone falls back to plain capture.",
            color = OsMuted,
            fontSize = 10.sp
        )
    }
}

// Studio, while live: change bitrate, fps and resolution mid-stream.
@Composable
fun LiveQualityCard() {
    if (!CaptureState.live) return
    var res by remember(CaptureState.liveRes) {
        mutableStateOf(CaptureState.liveRes)
    }
    var fps by remember(CaptureState.liveFps) {
        mutableStateOf(CaptureState.liveFps)
    }
    var kbps by remember(CaptureState.liveKbps) {
        mutableStateOf(CaptureState.liveKbps.toFloat())
    }
    val preset = mapOf("360p" to 800, "480p" to 1500, "720p" to 3500, "1080p" to 6000)

    PanelCard {
        Text("STREAM QUALITY (LIVE)", color = OsCrimson,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Now: ${CaptureState.liveRes}, ${CaptureState.liveFps} fps, " +
                "${CaptureState.liveKbps} kbps",
            fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Text("Resolution", color = OsMuted, fontSize = 11.sp)
        Row {
            listOf("360p", "480p", "720p", "1080p").forEach { r ->
                TextButton(onClick = {
                    res = r
                    kbps = (preset[r] ?: 3500).toFloat()
                }) {
                    Text(
                        r,
                        color = if (res == r) OsCrimson else OsMuted,
                        fontWeight =
                        if (res == r) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
        Text("Frames per second", color = OsMuted, fontSize = 11.sp)
        Row {
            listOf(15, 24, 30, 60).forEach { f ->
                TextButton(onClick = { fps = f }) {
                    Text(
                        "$f",
                        color = if (fps == f) OsCrimson else OsMuted,
                        fontWeight =
                        if (fps == f) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
        Text("Bitrate: ${kbps.toInt()} kbps", color = OsMuted, fontSize = 11.sp)
        Slider(
            value = kbps,
            onValueChange = { kbps = it },
            valueRange = 500f..8000f
        )
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                CaptureService.changeQuality(kbps.toInt(), fps, res)
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = OsCrimson)
        ) { Text("APPLY") }
        val m = CaptureState.qualityMsg
        if (m != null) {
            Spacer(Modifier.height(4.dp))
            Text(m, color = OsMuted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Bitrate and fps change instantly. A new resolution restarts " +
                "the video encoder: viewers may see a 1-2 second hiccup, " +
                "and if the new size gives no video HexCast switches " +
                "back by itself. Resolution cannot change while a " +
                "recording copy is also being saved.",
            color = OsMuted,
            fontSize = 10.sp
        )
    }
}
