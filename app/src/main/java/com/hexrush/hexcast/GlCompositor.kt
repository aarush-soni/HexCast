package com.hexrush.hexcast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

private fun fitText(p: Paint, text: String, maxW: Float, startSize: Float) {
    var size = startSize
    p.textSize = size
    while (p.measureText(text) > maxW && size > 12f) {
        size -= 2f
        p.textSize = size
    }
}

// The picture viewers get for a screensaver. kind = "start", "pause" or
// "end". Uses the image you chose for that screen, or makes one from your
// channel name.
fun buildSaverBitmap(context: Context, kind: String, w: Int, h: Int): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val prefs =
        context.getSharedPreferences("hexcast_stream", Context.MODE_PRIVATE)

    var drew = false
    val path = prefs.getString("saver_$kind", null)
    if (path != null && File(path).exists()) {
        val src = BitmapFactory.decodeFile(path)
        if (src != null) {
            val scale = max(w / src.width.toFloat(), h / src.height.toFloat())
            val dw = src.width * scale
            val dh = src.height * scale
            c.drawBitmap(
                src,
                null,
                RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            src.recycle()
            drew = true
        }
    }

    if (!drew) {
        val name = (prefs.getString("channel_name", "") ?: "")
            .trim().ifBlank { "HEXCAST" }
        val bg = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                Color.parseColor("#0D0D12"),
                Color.parseColor("#2A0A14"),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val big: String
        val small: String
        when (kind) {
            "pause" -> {
                big = "BE RIGHT BACK"
                small = name
            }
            "end" -> {
                big = "THANKS FOR WATCHING"
                small = name
            }
            else -> {
                big = name
                small = "STARTING SOON"
            }
        }

        val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        fitText(bigPaint, big, w * 0.86f, h * 0.12f)
        c.drawText(big, w / 2f, h * 0.50f, bigPaint)

        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E51E46")
        }
        c.drawRect(
            w * 0.32f, h * 0.55f, w * 0.68f, h * 0.55f + h * 0.01f, accent
        )

        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E51E46")
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.12f
        }
        fitText(smallPaint, small, w * 0.8f, h * 0.06f)
        c.drawText(small, w / 2f, h * 0.67f, smallPaint)
    }
    return bmp
}

// Sits between the screen capture and the video encoder. It redraws the
// screen at a steady frame rate, and can swap in the screensaver picture
// instantly. Runs its own OpenGL thread.
class GlCompositor(
    private val encoderSurface: Surface,
    width0: Int,
    height0: Int,
    private val fps: Int,
    private val saverProvider: (String) -> Bitmap?,
    private val saverMode: () -> String,
    // Chat box, timer, viewer count, logo drawn on top of the video.
    private val overlayLayer: StreamOverlayLayer? = null
) {
    @Volatile
    private var width = width0

    @Volatile
    private var height = height0

    private val thread = HandlerThread("hexcast-gl")
    private var handler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesProgram = 0
    private var texProgram = 0
    private var overlayTex = 0

    private var lastPtsNs = 0L

    private var overlayReady = false
    private var lastOverlayAt = 0L
    private var eglConfig: EGLConfig? = null
    private var oesTex = 0
    private val kinds = arrayOf("start", "pause", "end")
    private val saverTex = IntArray(3)
    private val saverReady = BooleanArray(3)

    private var surfaceTexture: SurfaceTexture? = null
    private var captureSurface: Surface? = null

    private val stMatrix = FloatArray(16)
    private val identity = FloatArray(16)
    private val flip = FloatArray(16)

    private val newFrame = AtomicBoolean(false)
    private var haveFrame = false

    @Volatile
    private var running = false

    @Volatile
    private var framesDrawn = 0L

    @Volatile
    private var skipped = 0L

    @Volatile
    private var lastError = ""

    @Volatile
    private var surfSize = ""

    fun diag(): String =
        "gl surf=$surfSize drawn=$framesDrawn blank=$skipped haveFrame=$haveFrame " +
            "saverReady=${saverReady.joinToString("")}" +
            (if (lastError.isNotEmpty()) " err=$lastError" else "")

    private var nextAt = 0L

    @Volatile
    private var interval = (1000L / fps.coerceAtLeast(1)).coerceAtLeast(8L)

    // Changes how many frames per second are sent, even mid-stream.
    fun setFps(f: Int) {
        interval = (1000L / f.coerceIn(5, 60)).coerceAtLeast(8L)
    }

    // Points the compositor at a new encoder surface (new resolution).
    // Returns null when it worked, otherwise a short reason.
    fun switchEncoder(surface: Surface, w: Int, h: Int): String? {
        val hd = handler ?: return "The compositor is not running."
        val latch = CountDownLatch(1)
        var result: String? = null
        hd.post {
            result = try {
                doSwitch(surface, w, h)
            } catch (e: Exception) {
                e.javaClass.simpleName + ": " + e.message
            }
            latch.countDown()
        }
        if (!latch.await(4, TimeUnit.SECONDS)) {
            return "The compositor did not answer."
        }
        return result
    }

    private fun doSwitch(surface: Surface, w: Int, h: Int): String? {
        val cfg = eglConfig ?: return "No EGL config."
        val ns = EGL14.eglCreateWindowSurface(
            eglDisplay, cfg, surface, intArrayOf(EGL14.EGL_NONE), 0
        )
        if (ns == null || ns == EGL14.EGL_NO_SURFACE) {
            return "Could not use the new encoder surface."
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, ns, ns, eglContext)) {
            EGL14.eglDestroySurface(eglDisplay, ns)
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
            return "Could not draw to the new encoder surface."
        }
        val old = eglSurface
        eglSurface = ns
        EGL14.eglDestroySurface(eglDisplay, old)
        width = w
        height = h
        surfSize = "${w}x$h"
        lastOverlayAt = 0L
        return null
    }

    private val vertices: FloatBuffer = floatBuffer(
        floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    )
    private val texCoords: FloatBuffer = floatBuffer(
        floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    )

    private fun floatBuffer(data: FloatArray): FloatBuffer {
        val b = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        b.put(data)
        b.position(0)
        return b
    }

    // Returns the Surface the screen capture should draw into.
    fun start(): Surface {
        Matrix.setIdentityM(identity, 0)
        Matrix.setIdentityM(flip, 0)
        flip[5] = -1f
        flip[13] = 1f
        Matrix.setIdentityM(stMatrix, 0)

        thread.start()
        val h = Handler(thread.looper)
        handler = h

        val latch = CountDownLatch(1)
        var error: Exception? = null
        h.post {
            try {
                setup()
            } catch (e: Exception) {
                error = e
            }
            latch.countDown()
        }
        if (!latch.await(8, TimeUnit.SECONDS)) {
            stop()
            throw IllegalStateException("The screen compositor did not start.")
        }
        val err = error
        if (err != null) {
            stop()
            throw err
        }

        running = true
        nextAt = SystemClock.uptimeMillis()
        h.post(tick)
        return captureSurface
            ?: throw IllegalStateException("No capture surface.")
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                renderOnce()
            } catch (e: Exception) {
                // keep going; a bad frame should not end the stream
                lastError = e.javaClass.simpleName + ":" + e.message
            }
            nextAt += interval
            val now = SystemClock.uptimeMillis()
            if (nextAt < now - interval * 3) nextAt = now
            handler?.postAtTime(this, nextAt)
        }
    }

    fun stop() {
        running = false
        val h = handler
        if (h != null) {
            h.removeCallbacksAndMessages(null)
            val latch = CountDownLatch(1)
            h.post {
                try {
                    cleanup()
                } catch (e: Exception) {
                    // ignore
                }
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
        }
        try {
            thread.quitSafely()
        } catch (e: Exception) {
            // ignore
        }
        handler = null
    }

    // ---------- OpenGL ----------

    private fun setup() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) {
            throw IllegalStateException("EGL init failed")
        }

        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(
                eglDisplay, attribs, 0, configs, 0, 1, count, 0
            ) || count[0] == 0
        ) {
            throw IllegalStateException("No EGL config")
        }
        eglConfig = configs[0]

        eglContext = EGL14.eglCreateContext(
            eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0
        )
        eglSurface = EGL14.eglCreateWindowSurface(
            eglDisplay, configs[0], encoderSurface,
            intArrayOf(EGL14.EGL_NONE), 0
        )
        if (!EGL14.eglMakeCurrent(
                eglDisplay, eglSurface, eglSurface, eglContext
            )
        ) {
            throw IllegalStateException("EGL make current failed")
        }

        val sz = IntArray(2)
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, sz, 0)
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, sz, 1)
        surfSize = "${sz[0]}x${sz[1]}/${width}x$height"

        val vs = "uniform mat4 uTexMatrix;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTexCoord;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_Position = aPosition;\n" +
            "  vTex = (uTexMatrix * aTexCoord).xy;\n" +
            "}\n"
        val fsOes = "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform samplerExternalOES sTex;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(sTex, vTex);\n" +
            "}\n"
        val fsTex = "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform sampler2D sTex;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(sTex, vTex);\n" +
            "}\n"
        oesProgram = makeProgram(vs, fsOes)
        texProgram = makeProgram(vs, fsTex)

        val ids = IntArray(5)
        GLES20.glGenTextures(5, ids, 0)
        overlayTex = ids[4]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
        setTexParams(GLES20.GL_TEXTURE_2D)
        oesTex = ids[0]
        saverTex[0] = ids[1]
        saverTex[1] = ids[2]
        saverTex[2] = ids[3]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        setTexParams(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)

        val st = SurfaceTexture(oesTex)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener({ newFrame.set(true) }, handler)
        surfaceTexture = st
        captureSurface = Surface(st)

        for (i in kinds.indices) {
            val bmp = try {
                saverProvider(kinds[i])
            } catch (e: Exception) {
                null
            }
            if (bmp != null) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, saverTex[i])
                setTexParams(GLES20.GL_TEXTURE_2D)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
                saverReady[i] = true
            }
        }
    }

    private fun setTexParams(target: Int) {
        GLES20.glTexParameteri(
            target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
        )
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw IllegalStateException("Shader error: $log")
        }
        return s
    }

    private fun makeProgram(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            throw IllegalStateException("Program link failed")
        }
        return p
    }

    private fun draw(program: Int, target: Int, texture: Int, matrix: FloatArray) {
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(target, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "sTex"), 0)
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(program, "uTexMatrix"),
            1, false, matrix, 0
        )
        val pos = GLES20.glGetAttribLocation(program, "aPosition")
        val tex = GLES20.glGetAttribLocation(program, "aTexCoord")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glEnableVertexAttribArray(tex)
        GLES20.glVertexAttribPointer(tex, 2, GLES20.GL_FLOAT, false, 0, texCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(tex)
    }

    private fun renderOnce() {
        val st = surfaceTexture ?: return

        // Always take the newest screen frame so the capture never stalls.
        if (newFrame.getAndSet(false)) {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            haveFrame = true
        }

        val prof = OnStream.active
        val saverIndex = kinds.indexOf(saverMode())
        val showSaver = saverIndex >= 0 && saverReady[saverIndex]

        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        // With nothing to show yet we still send black frames, so the
        // stream server always receives video.
        if (!showSaver && !haveFrame) {
            skipped += 1
        } else if (showSaver) {
            draw(texProgram, GLES20.GL_TEXTURE_2D, saverTex[saverIndex], flip)
        } else {
            draw(
                oesProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex, stMatrix
            )
        }

        // Chat box, timer, viewers, logo: redrawn at most 4 times a second,
        // and only when something changed.
        val layer = overlayLayer
        if (layer != null && layer.active()) {
            val now = SystemClock.uptimeMillis()
            if (now - lastOverlayAt >= 250) {
                lastOverlayAt = now
                val ob = layer.render(width, height)
                if (ob != null) {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, ob, 0)
                    overlayReady = true
                }
            }
            if (overlayReady) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(
                    GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
                )
                draw(texProgram, GLES20.GL_TEXTURE_2D, overlayTex, flip)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }

        var pts = System.nanoTime()
        if (pts <= lastPtsNs) pts = lastPtsNs + 1_000_000L
        lastPtsNs = pts
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, pts)
        val glErr = GLES20.glGetError()
        if (glErr != 0) lastError = "gl 0x" + Integer.toHexString(glErr)
        if (EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            framesDrawn += 1
        } else {
            lastError = "swap failed 0x" +
                Integer.toHexString(EGL14.eglGetError())
        }
    }

    private fun cleanup() {
        try {
            captureSurface?.release()
        } catch (e: Exception) {
            // ignore
        }
        captureSurface = null
        try {
            surfaceTexture?.release()
        } catch (e: Exception) {
            // ignore
        }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }
}
