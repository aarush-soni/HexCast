package com.hexrush.hexcast

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// What is drawn ONTO the video (viewers see it), for live streams and for
// screen recordings separately. Each item has an on/off switch, a position
// (x, y from 0 to 1 across the free space of the frame) and a size.
// Saved on the phone. Read live by the renderer, so changes show up within
// a fraction of a second, even in the middle of a stream.
object OnStream {
    const val STREAM = 0
    const val REC = 1

    // Switches: 0 chat, 1 timer, 2 viewers, 3 logo/name (4 is unused).
    const val K_CHAT = 0
    const val K_TIMER = 1
    const val K_VIEWERS = 2
    const val K_MARK = 3

    // Placed items: 0 chat box, 1 timer+viewers badge, 2 logo (3 is unused).
    const val P_CHAT = 0
    const val P_INFO = 1
    const val P_MARK = 2

    private var prefs: SharedPreferences? = null
    private var rev by mutableStateOf(0)

    // Goes up on every change so the renderer knows to redraw.
    @Volatile
    var version = 0
        private set

    // Which set the app screen is editing, and which one the running
    // capture uses.
    var editing by mutableStateOf(STREAM)

    @Volatile
    var active = STREAM

    private val flags = Array(2) { BooleanArray(5) }
    private val xs = Array(2) {
        floatArrayOf(0f, 0f, 1f, 1f)
    }
    private val ys = Array(2) {
        floatArrayOf(1f, 0f, 0f, 1f)
    }
    private val sizes = Array(2) { FloatArray(4) { 1f } }

    // Chat box, as a share of the video: width and height. 0 = automatic.
    private val chatWs = FloatArray(2)
    private val chatHs = FloatArray(2)

    // Look of each placed item (0 chat, 1 timer badge, 2 logo, 3 camera).
    // shape: 0 rounded box, 1 pill, 2 oval, 3 hexagon, 4 diamond, 5 star,
    // 6 heart. radius: corner roundness 0..1 (rounded box only).
    // aspect: chat = width multiplier, logo = width/height (0 = the
    // picture's own), camera = width/height.
    private val shapes = Array(2) { intArrayOf(0, 0, 0, 2) }
    private val radii = Array(2) { floatArrayOf(0.25f, 0.5f, 0.2f, 0.2f) }
    private val aspects = Array(2) { floatArrayOf(1f, 0f, 0f, 1f) }
    private val bgCols = Array(2) { IntArray(4) { 0xFF000000.toInt() } }
    private val bgAlphas = Array(2) { floatArrayOf(0.51f, 0.59f, 0f, 0f) }
    private val bdCols = Array(2) { IntArray(4) { 0xFFFFFFFF.toInt() } }
    private val bdWidths = Array(2) { floatArrayOf(0f, 0f, 0f, 4f) }

    var markPath by mutableStateOf<String?>(null)
        private set

    private fun key(p: Int) = if (p == REC) "osr_" else "oss_"

    fun init(context: Context) {
        if (prefs != null) return
        val pr = context.applicationContext
            .getSharedPreferences("hexcast_stream", Context.MODE_PRIVATE)
        prefs = pr
        for (p in 0..1) {
            val k = key(p)
            for (i in 0..4) {
                flags[p][i] = pr.getBoolean(k + "on$i", false)
            }
            for (i in 0..3) {
                xs[p][i] = pr.getFloat(k + "x$i", xs[p][i])
                ys[p][i] = pr.getFloat(k + "y$i", ys[p][i])
                sizes[p][i] = pr.getFloat(k + "s$i", 1f)
                shapes[p][i] = pr.getInt(k + "sh$i", shapes[p][i])
                radii[p][i] = pr.getFloat(k + "rd$i", radii[p][i])
                aspects[p][i] = pr.getFloat(k + "as$i", aspects[p][i])
                bgCols[p][i] = pr.getInt(k + "bg$i", bgCols[p][i])
                bgAlphas[p][i] = pr.getFloat(k + "ba$i", bgAlphas[p][i])
                bdCols[p][i] = pr.getInt(k + "bc$i", bdCols[p][i])
                bdWidths[p][i] = pr.getFloat(k + "bw$i", bdWidths[p][i])
            }
        }
        for (p in 0..1) {
            chatWs[p] = pr.getFloat(key(p) + "cw", 0f)
            chatHs[p] = pr.getFloat(key(p) + "ch", 0f)
        }
        markPath = pr.getString("os_mark_img", null)
        bump()
    }

    private fun bump() {
        rev++
        version++
    }

    fun flag(p: Int, k: Int): Boolean {
        if (rev < 0) return false
        return flags[p][k]
    }

    fun posX(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return xs[p][i]
    }

    fun posY(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return ys[p][i]
    }

    fun size(p: Int, i: Int): Float {
        if (rev < 0) return 1f
        return sizes[p][i]
    }

    fun shape(p: Int, i: Int): Int {
        if (rev < 0) return 0
        return shapes[p][i]
    }

    fun radius(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return radii[p][i]
    }

    fun aspect(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return aspects[p][i]
    }

    fun bgColor(p: Int, i: Int): Int {
        if (rev < 0) return 0
        return bgCols[p][i]
    }

    fun bgAlpha(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return bgAlphas[p][i]
    }

    fun bdColor(p: Int, i: Int): Int {
        if (rev < 0) return 0
        return bdCols[p][i]
    }

    fun bdWidth(p: Int, i: Int): Float {
        if (rev < 0) return 0f
        return bdWidths[p][i]
    }

    fun updateShape(p: Int, i: Int, v: Int) {
        shapes[p][i] = v
        prefs?.edit()?.putInt(key(p) + "sh$i", v)?.apply()
        bump()
    }

    private fun putF(name: String, p: Int, i: Int, v: Float) {
        prefs?.edit()?.putFloat(key(p) + name + i, v)?.apply()
        bump()
    }

    private fun putI(name: String, p: Int, i: Int, v: Int) {
        prefs?.edit()?.putInt(key(p) + name + i, v)?.apply()
        bump()
    }

    fun updateRadius(p: Int, i: Int, v: Float) {
        radii[p][i] = v.coerceIn(0f, 1f); putF("rd", p, i, radii[p][i])
    }

    fun chatW(p: Int): Float = chatWs[p]

    fun chatH(p: Int): Float = chatHs[p]

    // 0 = automatic, otherwise a share of the video width (0.15 .. 0.95).
    fun updateChatW(p: Int, v: Float) {
        chatWs[p] = if (v <= 0f) 0f else v.coerceIn(0.15f, 0.95f)
        prefs?.edit()?.putFloat(key(p) + "cw", chatWs[p])?.apply()
        bump()
    }

    // 0 = automatic (as tall as the messages), otherwise a share of the
    // video height (0.1 .. 0.95).
    fun updateChatH(p: Int, v: Float) {
        chatHs[p] = if (v <= 0f) 0f else v.coerceIn(0.1f, 0.95f)
        prefs?.edit()?.putFloat(key(p) + "ch", chatHs[p])?.apply()
        bump()
    }

    fun updateAspect(p: Int, i: Int, v: Float) {
        aspects[p][i] = v.coerceIn(0f, 3f); putF("as", p, i, aspects[p][i])
    }

    fun updateBgColor(p: Int, i: Int, v: Int) {
        bgCols[p][i] = v; putI("bg", p, i, v)
    }

    fun updateBgAlpha(p: Int, i: Int, v: Float) {
        bgAlphas[p][i] = v.coerceIn(0f, 1f); putF("ba", p, i, bgAlphas[p][i])
    }

    fun updateBdColor(p: Int, i: Int, v: Int) {
        bdCols[p][i] = v; putI("bc", p, i, v)
    }

    fun updateBdWidth(p: Int, i: Int, v: Float) {
        bdWidths[p][i] = v.coerceIn(0f, 16f); putF("bw", p, i, bdWidths[p][i])
    }

    fun anyOn(p: Int): Boolean = flags[p].any { it }

    fun updateFlag(p: Int, k: Int, v: Boolean) {
        flags[p][k] = v
        prefs?.edit()?.putBoolean(key(p) + "on$k", v)?.apply()
        bump()
    }

    fun updatePos(p: Int, i: Int, x: Float, y: Float) {
        xs[p][i] = x.coerceIn(0f, 1f)
        ys[p][i] = y.coerceIn(0f, 1f)
        prefs?.edit()
            ?.putFloat(key(p) + "x$i", xs[p][i])
            ?.putFloat(key(p) + "y$i", ys[p][i])
            ?.apply()
        bump()
    }

    fun updateSize(p: Int, i: Int, v: Float) {
        sizes[p][i] = v.coerceIn(0.4f, 2.5f)
        prefs?.edit()?.putFloat(key(p) + "s$i", sizes[p][i])?.apply()
        bump()
    }


    private fun putBool(k: String, v: Boolean) {
        prefs?.edit()?.putBoolean(k, v)?.apply()
        bump()
    }

    // Copies a downscaled copy of the chosen picture into app storage.
    fun saveMark(context: Context, uri: Uri): Boolean {
        val bmp = ImageUtil.loadScaled(context, uri, 512) ?: return false
        return try {
            val file = File(context.filesDir, "onstream_mark.png")
            file.outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            markPath = file.absolutePath
            prefs?.edit()?.putString("os_mark_img", file.absolutePath)?.apply()
            bump()
            true
        } catch (e: Exception) {
            false
        }
    }

    fun clearMark() {
        markPath = null
        prefs?.edit()?.remove("os_mark_img")?.apply()
        bump()
    }
}

// Shapes for overlay boxes, logos and the camera.
object ShapeKit {
    val names = listOf(
        "ROUNDED", "PILL", "OVAL", "HEXAGON", "DIAMOND", "STAR", "HEART"
    )

    // Corner points in a 0..1 box (y down), or null for box/oval shapes.
    fun polygon(shape: Int): FloatArray? {
        val pts = ArrayList<Float>()
        when (shape) {
            3 -> for (k in 0 until 6) {
                val a = k * PI / 3.0
                pts.add((0.5 + 0.5 * cos(a)).toFloat())
                pts.add((0.5 + 0.5 * sin(a)).toFloat())
            }
            4 -> pts.addAll(listOf(0.5f, 0f, 1f, 0.5f, 0.5f, 1f, 0f, 0.5f))
            5 -> for (k in 0 until 10) {
                val a = -PI / 2 + k * PI / 5.0
                val r = if (k % 2 == 0) 0.5 else 0.21
                pts.add((0.5 + r * cos(a)).toFloat())
                pts.add((0.5 + r * sin(a)).toFloat())
            }
            6 -> for (k in 0 until 72) {
                val t = k * 2.0 * PI / 72.0
                val x = 16.0 * sin(t) * sin(t) * sin(t)
                val y = -(13.0 * cos(t) - 5.0 * cos(2 * t) -
                    2.0 * cos(3 * t) - cos(4 * t))
                pts.add(x.toFloat())
                pts.add(y.toFloat())
            }
            else -> return null
        }
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (k in 0 until pts.size step 2) {
            minX = min(minX, pts[k]); maxX = max(maxX, pts[k])
            minY = min(minY, pts[k + 1]); maxY = max(maxY, pts[k + 1])
        }
        val out = FloatArray(pts.size)
        for (k in 0 until pts.size step 2) {
            out[k] = (pts[k] - minX) / (maxX - minX)
            out[k + 1] = (pts[k + 1] - minY) / (maxY - minY)
        }
        return out
    }

    fun path(shape: Int, r: RectF, radiusFrac: Float): Path {
        val path = Path()
        val poly = polygon(shape)
        if (poly != null) {
            val w = r.width()
            val h = r.height()
            path.moveTo(r.left + poly[0] * w, r.top + poly[1] * h)
            var k = 2
            while (k < poly.size) {
                path.lineTo(r.left + poly[k] * w, r.top + poly[k + 1] * h)
                k += 2
            }
            path.close()
            return path
        }
        when (shape) {
            1 -> {
                val rad = min(r.width(), r.height()) / 2f
                path.addRoundRect(r, rad, rad, Path.Direction.CW)
            }
            2 -> path.addOval(r, Path.Direction.CW)
            else -> {
                val rad = radiusFrac.coerceIn(0f, 1f) *
                    min(r.width(), r.height()) / 2f
                path.addRoundRect(r, rad, rad, Path.Direction.CW)
            }
        }
        return path
    }
}

// Where an item of size bw x bh goes: x,y are 0..1 across the free space.
fun overlayPlace(
    fx: Float, fy: Float, w: Float, h: Float, bw: Float, bh: Float
): Pair<Float, Float> {
    val m = 0.028f * min(w, h)
    val x = m + fx * (w - bw - 2 * m).coerceAtLeast(0f)
    val y = m + fy * (h - bh - 2 * m).coerceAtLeast(0f)
    return Pair(x, y)
}

// Draws the widgets (chat box, timer, viewer count, logo) onto one
// transparent picture the size of the video. The video compositor lays that
// picture over every frame. render() returns a new picture only when
// something changed, otherwise null.
class StreamOverlayLayer(
    private val elapsedMs: () -> Long,
    private val channelName: () -> String
) {
    private var bmp: Bitmap? = null
    private var canvas: Canvas? = null
    private var lastSig = ""
    private var markBmp: Bitmap? = null
    private var markFor: String? = null

    // Does this set need the picture at all?
    fun active(): Boolean {
        val p = OnStream.active
        return OnStream.flag(p, OnStream.K_CHAT) ||
            OnStream.flag(p, OnStream.K_TIMER) ||
            OnStream.flag(p, OnStream.K_VIEWERS) ||
            OnStream.flag(p, OnStream.K_MARK)
    }

    private fun clock(secs: Long): String =
        if (secs >= 3600) {
            String.format("%d:%02d:%02d", secs / 3600, (secs / 60) % 60, secs % 60)
        } else {
            String.format("%02d:%02d", secs / 60, secs % 60)
        }

    fun render(w: Int, h: Int): Bitmap? {
        val p = OnStream.active
        val rec = p == OnStream.REC
        val chatOn = !rec && OnStream.flag(p, OnStream.K_CHAT)
        val timerOn = OnStream.flag(p, OnStream.K_TIMER)
        val viewersOn = !rec && OnStream.flag(p, OnStream.K_VIEWERS)
        val markOn = OnStream.flag(p, OnStream.K_MARK)

        val secs = if (timerOn) elapsedMs() / 1000 else -1L
        val viewers =
            if (viewersOn && LiveChat.available) LiveChat.viewers else ""
        val chatV = if (chatOn) LiveChat.version else -1
        val name = channelName()
        val sig = "$w x $h|$p|${OnStream.version}|$chatV|$secs|$viewers|$name"
        var b = bmp
        if (sig == lastSig && b != null) return null
        lastSig = sig

        if (b == null || b.width != w || b.height != h) {
            b?.recycle()
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp = b
            canvas = Canvas(b)
        }
        val c = canvas ?: return null
        b.eraseColor(Color.TRANSPARENT)

        val base = min(w, h) / 720f
        if (chatOn) {
            drawChat(c, w, h, base * OnStream.size(p, OnStream.P_CHAT), p)
        }
        if (timerOn || viewersOn) {
            drawInfo(
                c, w, h, base * OnStream.size(p, OnStream.P_INFO), p,
                timerOn, viewersOn, secs, viewers
            )
        }
        if (markOn) {
            drawMark(
                c, w, h, base * OnStream.size(p, OnStream.P_MARK), p, name
            )
        }
        return b
    }

    private fun boxPaint(p: Int, i: Int): Paint? {
        val a = (OnStream.bgAlpha(p, i) * 255).toInt()
        if (a <= 0) return null
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (OnStream.bgColor(p, i) and 0xFFFFFF) or (a shl 24)
        }
    }

    private fun drawFill(c: Canvas, r: RectF, p: Int, i: Int) {
        val fill = boxPaint(p, i) ?: return
        c.drawPath(
            ShapeKit.path(OnStream.shape(p, i), r, OnStream.radius(p, i)),
            fill
        )
    }

    private fun drawBorder(c: Canvas, r: RectF, p: Int, i: Int, u: Float) {
        val bw = OnStream.bdWidth(p, i) * u
        if (bw < 0.4f) return
        val inset = bw / 2f
        val st = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = bw
            color = OnStream.bdColor(p, i)
            strokeJoin = Paint.Join.ROUND
        }
        c.drawPath(
            ShapeKit.path(
                OnStream.shape(p, i),
                RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset),
                OnStream.radius(p, i)
            ),
            st
        )
    }

    private fun drawInfo(
        c: Canvas, w: Int, h: Int, u: Float, p: Int,
        timerOn: Boolean, viewersOn: Boolean, secs: Long, viewers: String
    ) {
        val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textSize = 26f * u
        }
        val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f * u
        }
        val timerText = if (timerOn && secs >= 0) clock(secs) else ""
        val viewText =
            if (viewersOn && viewers.isNotBlank() && viewers != "-")
                "$viewers watching"
            else ""
        if (timerText.isEmpty() && viewText.isEmpty()) return

        val pad = 12f * u
        val dot = 9f * u
        val gap = 18f * u
        var inner = 0f
        if (timerText.isNotEmpty()) inner += dot * 2 + 8f * u + bold.measureText(timerText)
        if (timerText.isNotEmpty() && viewText.isNotEmpty()) inner += gap
        if (viewText.isNotEmpty()) inner += soft.measureText(viewText)
        val bw = inner + pad * 2
        val bh = 26f * u + pad * 1.6f
        val (x, y) = overlayPlace(
            OnStream.posX(p, OnStream.P_INFO),
            OnStream.posY(p, OnStream.P_INFO),
            w.toFloat(), h.toFloat(), bw, bh
        )

        val box = RectF(x, y, x + bw, y + bh)
        drawFill(c, box, p, OnStream.P_INFO)
        drawBorder(c, box, p, OnStream.P_INFO, u)

        var cx = x + pad
        val cy = y + bh / 2f
        val textY = cy + 9f * u
        if (timerText.isNotEmpty()) {
            val red = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E51E46")
            }
            c.drawCircle(cx + dot, cy, dot, red)
            cx += dot * 2 + 8f * u
            c.drawText(timerText, cx, textY, bold)
            cx += bold.measureText(timerText) + gap
        }
        if (viewText.isNotEmpty()) {
            c.drawText(viewText, cx, textY - 1f * u, soft)
        }
    }

    private fun drawChat(c: Canvas, w: Int, h: Int, u: Float, p: Int) {
        val chFrac = OnStream.chatH(p)
        val cwFrac = OnStream.chatW(p)
        val fixedH = chFrac > 0f
        val lines = LiveChat.snapshot().takeLast(if (fixedH) 40 else 6)
        if (lines.isEmpty()) return
        val cw = if (cwFrac > 0f) w * cwFrac else min(
            w * 0.95f,
            (if (w > h) w * 0.36f else w * 0.72f) *
                OnStream.size(p, OnStream.P_CHAT) *
                OnStream.aspect(p, OnStream.P_CHAT).coerceAtLeast(0.3f)
        )
        val pad = 10f * u
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 20f * u
            color = Color.WHITE
            setShadowLayer(2f * u, 0f, 1f * u, Color.BLACK)
        }
        val textW = (cw - pad * 2).toInt().coerceAtLeast(40)

        val layouts = ArrayList<StaticLayout>()
        for (l in lines) {
            val sb = SpannableStringBuilder()
            val nameColor = when (l.source) {
                "T" -> 0xFFB48CFF.toInt()
                "K" -> 0xFF53FC18.toInt()
                else -> 0xFFFF7A7A.toInt()
            }
            sb.append(l.author)
            sb.setSpan(
                ForegroundColorSpan(nameColor), 0, sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            sb.setSpan(
                StyleSpan(Typeface.BOLD), 0, sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            sb.append("  ").append(l.text)
            layouts.add(
                StaticLayout.Builder
                    .obtain(sb, 0, sb.length, tp, textW)
                    .setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .build()
            )
        }

        val gap = 6f * u
        val maxH = if (fixedH) h * chFrac else h * 0.45f
        fun total(): Float =
            layouts.sumOf { it.height.toDouble() }.toFloat() +
                gap * (layouts.size - 1).coerceAtLeast(0) + pad * 2
        while (layouts.size > 1 && total() > maxH) layouts.removeAt(0)

        val contentH = total()
        val bh = if (fixedH) h * chFrac else contentH
        val (x, y) = overlayPlace(
            OnStream.posX(p, OnStream.P_CHAT),
            OnStream.posY(p, OnStream.P_CHAT),
            w.toFloat(), h.toFloat(), cw, bh
        )
        val box = RectF(x, y, x + cw, y + bh)
        drawFill(c, box, p, OnStream.P_CHAT)
        drawBorder(c, box, p, OnStream.P_CHAT, u)

        // A fixed-height box fills from the bottom, like a normal chat.
        var ty = if (fixedH) y + bh - contentH + pad else y + pad
        for (lay in layouts) {
            c.save()
            c.translate(x + pad, ty)
            lay.draw(c)
            c.restore()
            ty += lay.height + gap
        }
    }

    private fun drawMark(
        c: Canvas, w: Int, h: Int, u: Float, p: Int, name: String
    ) {
        val fx = OnStream.posX(p, OnStream.P_MARK)
        val fy = OnStream.posY(p, OnStream.P_MARK)
        val path = OnStream.markPath
        if (path != null && File(path).exists()) {
            if (markFor != path) {
                markBmp?.recycle()
                markBmp = BitmapFactory.decodeFile(path)
                markFor = path
            }
            val mb = markBmp
            if (mb != null && mb.width > 0 && mb.height > 0) {
                var dh = 90f * u
                val asp = OnStream.aspect(p, OnStream.P_MARK)
                var dw = if (asp > 0.2f) dh * asp else dh * mb.width / mb.height
                if (dw > w * 0.6f) {
                    val k = w * 0.6f / dw
                    dw *= k
                    dh *= k
                }
                val (x, y) = overlayPlace(fx, fy, w.toFloat(), h.toFloat(), dw, dh)
                val box = RectF(x, y, x + dw, y + dh)
                drawFill(c, box, p, OnStream.P_MARK)
                // Picture cropped to the chosen shape (smooth edges).
                val sh = BitmapShader(mb, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val mx = Matrix()
                val cover = max(dw / mb.width, dh / mb.height)
                mx.setScale(cover, cover)
                mx.postTranslate(
                    x + (dw - mb.width * cover) / 2f,
                    y + (dh - mb.height * cover) / 2f
                )
                sh.setLocalMatrix(mx)
                val pt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    .apply { shader = sh; alpha = 230 }
                c.drawPath(
                    ShapeKit.path(
                        OnStream.shape(p, OnStream.P_MARK), box,
                        OnStream.radius(p, OnStream.P_MARK)
                    ),
                    pt
                )
                drawBorder(c, box, p, OnStream.P_MARK, u)
                return
            }
        }
        val text = name.trim()
        if (text.isEmpty()) return
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 225
            typeface = Typeface.DEFAULT_BOLD
            textSize = 30f * u
            setShadowLayer(3f * u, 0f, 1f * u, Color.BLACK)
        }
        val tw = tp.measureText(text)
        val (x, y) = overlayPlace(fx, fy, w.toFloat(), h.toFloat(), tw, 30f * u)
        c.drawText(text, x, y + 26f * u, tp)
    }
}
