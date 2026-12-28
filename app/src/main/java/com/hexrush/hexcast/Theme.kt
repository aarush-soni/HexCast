package com.hexrush.hexcast

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

// ---------------------------------------------------------------------
// Palette
// ---------------------------------------------------------------------
val HxBg = Color(0xFF0B0B10)
val HxCrimson = Color(0xFFE51E46)
val HxCrimsonDeep = Color(0xFF7A0F26)
val HxPanel = Color(0xFF16161D)
val HxPanel2 = Color(0xFF1F1F29)
val HxLine = Color(0xFF2A2A36)
val HxMuted = Color(0xFF9999A5)
val HxGreen = Color(0xFF39D98A)
val HxAmber = Color(0xFFFFB02E)

@Composable
fun HexTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = HxCrimson,
            onPrimary = Color.White,
            background = HxBg,
            surface = HxPanel,
            onBackground = Color.White,
            onSurface = Color.White,
            surfaceVariant = HxPanel2,
            onSurfaceVariant = HxMuted,
            outline = Color(0xFF3A3A48),
            outlineVariant = HxLine,
            secondary = HxCrimson,
            surfaceContainer = HxPanel,
            surfaceContainerHigh = HxPanel2,
            surfaceContainerHighest = HxPanel2
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(12.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(26.dp)
        ),
        content = content
    )
}

// ---------------------------------------------------------------------
// Shared building blocks (the names are used by other screens too)
// ---------------------------------------------------------------------
@Composable
fun PageTitle(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(4.dp)
                .height(46.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    Brush.verticalGradient(listOf(HxCrimson, HxCrimsonDeep))
                )
        )
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
            Text(subtitle, color = HxMuted, fontSize = 14.sp)
        }
    }
}

@Composable
fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(HxPanel)
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(HxCrimson.copy(alpha = 0.32f), HxLine, HxLine)
                ),
                RoundedCornerShape(20.dp)
            )
            .padding(18.dp),
        content = content
    )
}

@Composable
fun StatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            color = HxCrimson,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Text(label, color = HxMuted, fontSize = 12.sp)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(HxCrimson)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text.uppercase(),
            color = HxMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp
        )
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(HxPanel2)
            .padding(vertical = 14.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            value,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(label, color = HxMuted, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
    }
}

@Composable
fun PulseDot(color: Color, size: Dp = 12.dp) {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(
        0.25f, 1f,
        infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "pa"
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = a }
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun rememberTick(everyMs: Long = 30_000L): Int {
    var n by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(everyMs)
            n++
        }
    }
    return n
}

fun countdownText(start: Instant?): String {
    if (start == null) return "No time set"
    val mins = Duration.between(Instant.now(), start).toMinutes()
    return when {
        mins < -10 -> "Past due"
        mins <= 0 -> "Starting now"
        mins < 60 -> "in $mins min"
        mins < 60 * 24 -> "in ${mins / 60}h ${mins % 60}m"
        else -> "in ${mins / (60 * 24)}d ${(mins % (60 * 24)) / 60}h"
    }
}

// ---------------------------------------------------------------------
// Logo
// ---------------------------------------------------------------------
@Composable
fun rememberLogo(): ImageBitmap? {
    val ctx = LocalContext.current
    return remember {
        try {
            val id = ctx.resources.getIdentifier(
                "hexcast_logo", "drawable", ctx.packageName
            )
            if (id == 0) null
            else BitmapFactory.decodeResource(ctx.resources, id)
                ?.asImageBitmap()
        } catch (e: Throwable) {
            null
        }
    }
}

@Composable
fun HexLogo(size: Dp, modifier: Modifier = Modifier) {
    val bmp = rememberLogo()
    val shape = RoundedCornerShape(size * 0.22f)
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = "HexCast",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(
                    Brush.linearGradient(listOf(HxCrimson, HxCrimsonDeep))
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "H",
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = (size.value * 0.5f).sp
            )
        }
    }
}

// ---------------------------------------------------------------------
// Opening animation
// ---------------------------------------------------------------------
@Composable
fun HexSplash(onDone: () -> Unit) {
    val scale = remember { Animatable(0.5f) }
    val alpha = remember { Animatable(0f) }
    val text = remember { Animatable(0f) }

    val inf = rememberInfiniteTransition(label = "splash")
    val glow by inf.animateFloat(
        0.55f, 1f,
        infiniteRepeatable(tween(900, easing = FastOutSlowInEasing),
            RepeatMode.Reverse),
        label = "glow"
    )
    val ring by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "ring"
    )

    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(450)) }
        launch {
            scale.animateTo(
                1f,
                spring(
                    dampingRatio = 0.5f,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        delay(650)
        text.animateTo(1f, tween(600))
        delay(1000)
        onDone()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDone() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f - 40.dp.toPx())
            val r = size.minDimension * 0.62f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        HxCrimson.copy(alpha = 0.34f * glow * alpha.value),
                        Color.Transparent
                    ),
                    center = c,
                    radius = r
                ),
                radius = r,
                center = c
            )
            val rr = 90.dp.toPx() + ring * 110.dp.toPx()
            drawCircle(
                color = HxCrimson.copy(alpha = (1f - ring) * 0.35f * alpha.value),
                radius = rr,
                center = c,
                style = Stroke(width = 2.dp.toPx())
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(bottom = 80.dp)
        ) {
            HexLogo(
                size = 150.dp,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                }
            )
            Spacer(Modifier.height(30.dp))
            Text(
                "HEXCAST",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 9.sp,
                modifier = Modifier.graphicsLayer {
                    this.alpha = text.value
                    translationY = (1f - text.value) * 24f
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Your stream. Your control.",
                color = HxMuted,
                fontSize = 13.sp,
                letterSpacing = 1.sp,
                modifier = Modifier.graphicsLayer {
                    this.alpha = text.value
                    translationY = (1f - text.value) * 24f
                }
            )
        }
        Text(
            "A Hexeck Production",
            color = HxMuted,
            fontSize = 12.sp,
            letterSpacing = 3.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp)
                .graphicsLayer { this.alpha = text.value }
        )
    }
}

// ---------------------------------------------------------------------
// Drawn icons + bottom navigation
// ---------------------------------------------------------------------
@Composable
fun NavIcon(kind: String, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.09f
        val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            "Home" -> {
                val roof = Path().apply {
                    moveTo(w * 0.10f, h * 0.50f)
                    lineTo(w * 0.50f, h * 0.14f)
                    lineTo(w * 0.90f, h * 0.50f)
                }
                drawPath(roof, tint, style = st)
                val body = Path().apply {
                    moveTo(w * 0.22f, h * 0.42f)
                    lineTo(w * 0.22f, h * 0.86f)
                    lineTo(w * 0.78f, h * 0.86f)
                    lineTo(w * 0.78f, h * 0.42f)
                }
                drawPath(body, tint, style = st)
                drawLine(
                    tint, Offset(w * 0.42f, h * 0.86f),
                    Offset(w * 0.42f, h * 0.60f), strokeWidth = sw,
                    cap = StrokeCap.Round
                )
                drawLine(
                    tint, Offset(w * 0.58f, h * 0.86f),
                    Offset(w * 0.58f, h * 0.60f), strokeWidth = sw,
                    cap = StrokeCap.Round
                )
                drawLine(
                    tint, Offset(w * 0.42f, h * 0.60f),
                    Offset(w * 0.58f, h * 0.60f), strokeWidth = sw,
                    cap = StrokeCap.Round
                )
            }
            "Schedule" -> {
                drawRoundRect(
                    tint, Offset(w * 0.14f, h * 0.20f),
                    Size(w * 0.72f, h * 0.68f),
                    CornerRadius(w * 0.12f), style = st
                )
                drawLine(
                    tint, Offset(w * 0.14f, h * 0.42f),
                    Offset(w * 0.86f, h * 0.42f), strokeWidth = sw
                )
                drawLine(
                    tint, Offset(w * 0.32f, h * 0.08f),
                    Offset(w * 0.32f, h * 0.28f), strokeWidth = sw,
                    cap = StrokeCap.Round
                )
                drawLine(
                    tint, Offset(w * 0.68f, h * 0.08f),
                    Offset(w * 0.68f, h * 0.28f), strokeWidth = sw,
                    cap = StrokeCap.Round
                )
                val dot = w * 0.055f
                drawCircle(tint, dot, Offset(w * 0.34f, h * 0.60f))
                drawCircle(tint, dot, Offset(w * 0.50f, h * 0.60f))
                drawCircle(tint, dot, Offset(w * 0.66f, h * 0.60f))
                drawCircle(tint, dot, Offset(w * 0.34f, h * 0.74f))
                drawCircle(tint, dot, Offset(w * 0.50f, h * 0.74f))
            }
            "Studio" -> {
                val c = Offset(w / 2f, h / 2f)
                drawCircle(tint, w * 0.11f, c)
                listOf(0.27f, 0.43f).forEach { rad ->
                    val d = w * rad * 2f
                    drawArc(
                        tint, -48f, 96f, false,
                        Offset(c.x - d / 2f, c.y - d / 2f), Size(d, d),
                        style = st
                    )
                    drawArc(
                        tint, 132f, 96f, false,
                        Offset(c.x - d / 2f, c.y - d / 2f), Size(d, d),
                        style = st
                    )
                }
            }
            "Voice" -> {
                val xs = floatArrayOf(0.18f, 0.34f, 0.50f, 0.66f, 0.82f)
                val hs = floatArrayOf(0.20f, 0.46f, 0.70f, 0.46f, 0.20f)
                for (i in 0 until 5) {
                    drawLine(
                        tint, Offset(w * xs[i], h * (0.5f - hs[i] / 2f)),
                        Offset(w * xs[i], h * (0.5f + hs[i] / 2f)),
                        strokeWidth = sw * 1.2f, cap = StrokeCap.Round
                    )
                }
            }
            "Settings" -> {
                val c = Offset(w / 2f, h / 2f)
                drawCircle(tint, w * 0.17f, c, style = st)
                drawCircle(tint, w * 0.29f, c, style = st)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val ca = Math.cos(a).toFloat()
                    val sa = Math.sin(a).toFloat()
                    drawLine(
                        tint,
                        Offset(c.x + ca * w * 0.34f, c.y + sa * w * 0.34f),
                        Offset(c.x + ca * w * 0.45f, c.y + sa * w * 0.45f),
                        strokeWidth = sw * 1.3f, cap = StrokeCap.Round
                    )
                }
            }
            "Audio" -> {
                // simple equaliser bars
                val bars = listOf(0.35f, 0.7f, 0.5f, 0.85f, 0.45f)
                bars.forEachIndexed { i, f ->
                    val x = w * (0.16f + i * 0.17f)
                    drawLine(
                        tint, Offset(x, h * (0.5f + f / 2f)),
                        Offset(x, h * (0.5f - f / 2f)),
                        strokeWidth = sw * 1.2f, cap = StrokeCap.Round
                    )
                }
            }
            else -> drawCircle(tint, w * 0.3f, Offset(w / 2f, h / 2f), style = st)
        }
    }
}

@Composable
fun HexNavBar(current: String, onSelect: (String) -> Unit) {
    val items = listOf("Home", "Schedule", "Studio", "Voice", "Settings")
    Surface(color = HxPanel, modifier = Modifier.fillMaxWidth()) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(HxLine)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                items.forEach { name ->
                    val sel = name == current
                    val tint by animateColorAsState(
                        if (sel) HxCrimson else HxMuted,
                        tween(220), label = "tint"
                    )
                    val pill by animateFloatAsState(
                        if (sel) 1f else 0f, tween(260), label = "pill"
                    )
                    val sc by animateFloatAsState(
                        if (sel) 1.12f else 1f,
                        spring(dampingRatio = 0.45f), label = "sc"
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(name) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .width(58.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .drawBehind {
                                    drawRect(
                                        HxCrimson.copy(alpha = 0.18f * pill)
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            NavIcon(
                                name, tint,
                                Modifier
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = sc
                                        scaleY = sc
                                    }
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            name,
                            color = tint,
                            fontSize = 11.sp,
                            fontWeight = if (sel) FontWeight.Bold
                            else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
