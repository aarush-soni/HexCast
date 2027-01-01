package com.hexrush.hexcast

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs

private val OvCrimson = Color.parseColor("#E51E46")
private val OvPanel = Color.parseColor("#191920")
private val OvMuted = Color.parseColor("#9999A5")
private val OvDark = Color.parseColor("#2A2A33")

// The floating panel you see while streaming. Locked: touches pass straight
// through to the game and you only see the viewer count and chat. Tap the
// round handle to unlock: tabs appear (Chat, Audio, Saver, More) and each
// shows only its own controls. Drag the handle to move the panel.
class LiveOverlay(private val context: Context) {

    private val overlayType =
        if (context is HexA11yService) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private val wm =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private var root: LinearLayout? = null
    private var handle: TextView? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var handleParams: WindowManager.LayoutParams? = null

    private var header: TextView? = null
    private var tabBar: LinearLayout? = null
    private val tabButtons = ArrayList<TextView>()
    private var chatScroll: ScrollView? = null
    private var chatText: TextView? = null
    private var audioPane: LinearLayout? = null
    private var saverPane: LinearLayout? = null
    private var morePane: LinearLayout? = null

    private var gameSeek: SeekBar? = null
    private var micSeek: SeekBar? = null
    private var musicSeek: SeekBar? = null
    private var musicMute: TextView? = null
    private var opacitySeek: SeekBar? = null
    private var gameMute: TextView? = null
    private var micMute: TextView? = null
    private var friendsSeek: SeekBar? = null
    private var friendsMute: TextView? = null
    private var saverButton: TextView? = null
    private var saverButton2: TextView? = null
    private var saverStatus: TextView? = null
    private var endButton: TextView? = null
    private val osPills = ArrayList<TextView>()
    private var bitrateSeek: SeekBar? = null
    private var lastBitrateSent = 0
    private var targetsBox: LinearLayout? = null
    private var lastTargetsSig = ""
    private var confirmTarget = -1

    private var shown = false
    private var locked = true
    private var tab = 0
    private var seeking = false
    private var confirmEnd = false
    private var lastChatVersion = -1
    private var appliedAlpha = -1f

    private fun dp(v: Int): Int = (v * density).toInt()

    private fun baseFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun label(text: String, size: Float, color: Int): TextView =
        TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color)
        }

    private fun pill(text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = GradientDrawable().apply {
                setColor(OvDark)
                cornerRadius = dp(8).toFloat()
            }
        }

    private fun paint(view: TextView, color: Int) {
        (view.background as? GradientDrawable)?.setColor(color)
    }

    private fun seek(max: Int, onChange: (Int) -> Unit): SeekBar =
        SeekBar(context).apply {
            this.max = max
            progressTintList = ColorStateList.valueOf(OvCrimson)
            thumbTintList = ColorStateList.valueOf(OvCrimson)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    s: SeekBar?,
                    p: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) onChange(p)
                }

                override fun onStartTrackingTouch(s: SeekBar?) {
                    seeking = true
                }

                override fun onStopTrackingTouch(s: SeekBar?) {
                    seeking = false
                }
            })
        }

    private fun row(name: String, bar: SeekBar, extra: View?): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                label(name, 10f, OvMuted),
                LinearLayout.LayoutParams(
                    dp(44),
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                bar,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
            if (extra != null) {
                addView(
                    extra,
                    LinearLayout.LayoutParams(
                        dp(52),
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(4) }
                )
            }
        }

    private fun saveOpacity(v: Float) {
        val c = v.coerceIn(0.2f, 0.8f)
        CaptureState.overlayOpacity = c
        context.getSharedPreferences("hexcast_stream", Context.MODE_PRIVATE)
            .edit().putFloat("overlay_alpha", c).apply()
        applyAlpha()
    }

    private fun applyAlpha() {
        val a = CaptureState.overlayOpacity.coerceIn(0.2f, 0.8f)
        val r = root
        val h = handle
        val rp = rootParams
        val hp = handleParams
        if (r == null || h == null || rp == null || hp == null) return
        // Android 12+ drops touches that pass through a window more than 80%
        // opaque, so this must never go above 0.8.
        rp.alpha = a
        hp.alpha = maxOf(a, 0.5f)
        appliedAlpha = a
        try {
            wm.updateViewLayout(r, rp)
            wm.updateViewLayout(h, hp)
        } catch (e: Exception) {
            // overlay already gone
        }
    }

    private fun endLabel(): String =
        "END STREAM"

    // Shows only what belongs to the current state: locked = chat only;
    // unlocked = tab bar plus the selected tab.
    private fun updateVisibility() {
        val open = !locked
        tabBar?.visibility = if (open) View.VISIBLE else View.GONE
        chatScroll?.visibility =
            if (!open || tab == 0) View.VISIBLE else View.GONE
        audioPane?.visibility =
            if (open && tab == 1) View.VISIBLE else View.GONE
        saverPane?.visibility =
            if (open && tab == 2) View.VISIBLE else View.GONE
        morePane?.visibility =
            if (open && tab == 3) View.VISIBLE else View.GONE
        for (i in tabButtons.indices) {
            paint(tabButtons[i], if (i == tab) OvCrimson else OvDark)
        }
        val r = root
        val rp = rootParams
        if (r != null && rp != null) {
            try {
                wm.updateViewLayout(r, rp)
            } catch (e: Exception) {
                // overlay already gone
            }
        }
    }

    private fun setLocked(value: Boolean) {
        locked = value
        val rp = rootParams ?: return
        rp.flags = if (locked)
            rp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else
            rp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        handle?.text = if (locked) "🔒" else "✋"
        updateVisibility()
        // Push the touch state again shortly after: if the first update is
        // dropped, the panel would look open but stay untouchable.
        handler.postDelayed({ pushTouchState() }, 150)
        handler.postDelayed({ pushTouchState() }, 700)
    }

    private fun pushTouchState() {
        val r = root
        val rp = rootParams
        if (r == null || rp == null || !shown) return
        rp.flags = if (locked)
            rp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else
            rp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            wm.updateViewLayout(r, rp)
        } catch (e: Exception) {
            // overlay already gone
        }
    }

    private fun pane(): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }

    fun show() {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(OvPanel)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), OvCrimson)
            }
        }

        val head = label("", 11f, Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
        panel.addView(head)

        // ----- tab bar -----
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }
        listOf("CHAT", "AUDIO", "SAVER", "MORE").forEachIndexed { i, name ->
            val b = pill(name).apply {
                setOnClickListener {
                    tab = i
                    updateVisibility()
                }
            }
            tabButtons.add(b)
            bar.addView(
                b,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { if (i > 0) leftMargin = dp(3) }
            )
        }
        panel.addView(bar)

        // ----- chat -----
        val scroll = ScrollView(context)
        val chat = label("", 11f, Color.WHITE)
        scroll.addView(chat)
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(105)
            ).apply { topMargin = dp(4) }
        )

        // ----- audio tab -----
        val audio = pane()
        val gMute = pill("MUTE").apply {
            setOnClickListener {
                CaptureState.gameMuted = !CaptureState.gameMuted
            }
        }
        val gSeek = seek(200) { CaptureState.gameVolume = it / 100f }
        audio.addView(row("GAME", gSeek, gMute))
        val mMute = pill("MUTE").apply {
            setOnClickListener {
                CaptureState.micMuted = !CaptureState.micMuted
            }
        }
        val mSeek = seek(200) { CaptureState.micVolume = it / 100f }
        audio.addView(row("MIC", mSeek, mMute))
        val fMute = pill("MUTE").apply {
            setOnClickListener {
                CaptureState.friendsMuted = !CaptureState.friendsMuted
            }
        }
        val fSeek = seek(200) { CaptureState.friendsVolume = it / 100f }
        audio.addView(row("FRIENDS", fSeek, fMute))
        val muMute = pill("MUTE").apply {
            setOnClickListener {
                CaptureState.musicMuted = !CaptureState.musicMuted
            }
        }
        val muSeek = seek(100) { CaptureState.musicVolume = it / 100f }
        audio.addView(row("MUSIC", muSeek, muMute))
        panel.addView(audio)

        // ----- saver tab -----
        val saver = pane()
        val sStatus = label("", 10f, OvMuted)
        saver.addView(sStatus)
        val sBtn = pill("PAUSE").apply {
            textSize = 11f
            setOnClickListener {
                when (CaptureState.saverMode) {
                    "none" -> CaptureState.showSaver("pause")
                    "start", "pause" -> CaptureState.showSaver("none")
                    else -> {}
                }
            }
        }
        saver.addView(
            sBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        val sBtn2 = pill("SHOW START SCREEN").apply {
            setOnClickListener {
                if (CaptureState.saverMode == "none") {
                    CaptureState.showSaver("start")
                }
            }
        }
        saver.addView(
            sBtn2,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        saver.addView(
            label(
                "Screensavers mute your game and mic while they show.",
                10f,
                OvMuted
            ).apply { setPadding(0, dp(4), 0, 0) }
        )
        panel.addView(saver)

        // ----- more tab -----
        val more = pane()
        val oSeek = seek(60) { saveOpacity((it + 20) / 100f) }
        more.addView(row("OPACITY", oSeek, null))

        OnStream.init(context)
        more.addView(
            label("ON STREAM (viewers see it)", 10f, OvMuted)
                .apply { setPadding(0, dp(6), 0, dp(2)) }
        )
        val osRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        listOf("CHAT", "TIME", "VIEWS", "LOGO").forEachIndexed { i, n ->
            val pl = pill(n).apply {
                setOnClickListener {
                    val pr = OnStream.active
                    OnStream.updateFlag(pr, i, !OnStream.flag(pr, i))
                    refreshOnStream()
                }
            }
            osPills.add(pl)
            osRow.addView(
                pl,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { if (i > 0) leftMargin = dp(3) }
            )
        }
        more.addView(osRow)

        val tBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        targetsBox = tBox
        more.addView(tBox)

        val bSeek = seek(75) { v ->
            val k = 500 + v * 100
            if (kotlin.math.abs(k - lastBitrateSent) >= 200) {
                lastBitrateSent = k
                CaptureService.setBitrateLive(k)
            }
        }
        bitrateSeek = bSeek
        more.addView(
            row("QUALITY", bSeek, null),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        val end = pill(endLabel()).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            paint(this, OvCrimson)
            setOnClickListener {
                if (confirmEnd) {
                    CaptureService.stop(context)
                } else {
                    confirmEnd = true
                    text = "TAP AGAIN TO CONFIRM"
                    handler.postDelayed({
                        confirmEnd = false
                        text = endLabel()
                    }, 3000)
                }
            }
        }
        more.addView(
            end,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        panel.addView(more)

        val pp = WindowManager.LayoutParams(
            dp(230),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            baseFlags() or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(110) + dp(46)
            alpha = CaptureState.overlayOpacity.coerceIn(0.2f, 0.8f)
        }

        // ----- handle -----
        val h = TextView(context).apply {
            text = "🔒"
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OvCrimson)
            }
        }
        val hp = WindowManager.LayoutParams(
            dp(40),
            dp(40),
            overlayType,
            baseFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(110)
            alpha = maxOf(CaptureState.overlayOpacity, 0.5f).coerceAtMost(0.8f)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        h.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = hp.x
                    startY = hp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!dragging && (abs(dx) > dp(8) || abs(dy) > dp(8))) {
                        dragging = true
                    }
                    if (dragging) {
                        hp.x = startX + dx
                        hp.y = startY + dy
                        pp.x = hp.x
                        pp.y = hp.y + dp(46)
                        try {
                            wm.updateViewLayout(h, hp)
                            wm.updateViewLayout(panel, pp)
                        } catch (e2: Exception) {
                            // overlay already gone
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) setLocked(!locked)
                    true
                }
                else -> false
            }
        }

        wm.addView(panel, pp)
        wm.addView(h, hp)

        root = panel
        handle = h
        rootParams = pp
        handleParams = hp
        header = head
        tabBar = bar
        chatScroll = scroll
        chatText = chat
        audioPane = audio
        saverPane = saver
        morePane = more
        gameSeek = gSeek
        micSeek = mSeek
        musicSeek = muSeek
        musicMute = muMute
        opacitySeek = oSeek
        gameMute = gMute
        micMute = mMute
        friendsSeek = fSeek
        friendsMute = fMute
        saverButton = sBtn
        saverButton2 = sBtn2
        saverStatus = sStatus
        endButton = end
        appliedAlpha = pp.alpha
        locked = true
        shown = true

        updateVisibility()
        refresh()
        handler.postDelayed(tick, 400)
    }

    private var tickCount = 0

    private val tick = object : Runnable {
        override fun run() {
            if (!shown) return
            refresh()
            refreshOnStream()
            tickCount++
            if (!locked && tickCount % 3 == 0) pushTouchState()
            handler.postDelayed(this, 400)
        }
    }

    private fun refreshOnStream() {
        osPills.forEachIndexed { i, p ->
            paint(p, if (OnStream.flag(OnStream.active, i)) OvCrimson else OvDark)
        }
        val bs = bitrateSeek
        if (bs != null && !seeking) {
            bs.progress = ((CaptureState.liveKbps - 500) / 100).coerceIn(0, 75)
        }
    }

    private fun renderChat() {
        val text = chatText ?: return
        val scroll = chatScroll ?: return
        val lines = LiveChat.snapshot()
        val sb = SpannableStringBuilder()
        if (lines.isEmpty()) {
            sb.append(LiveChat.emptyMessage())
        } else {
            for (line in lines.takeLast(40)) {
                if (line.source.isNotEmpty()) {
                    val ts = sb.length
                    sb.append(if (line.source == "K") "[K] " else "[TW] ")
                    sb.setSpan(
                        ForegroundColorSpan(
                            if (line.source == "K") 0xFF53FC18.toInt()
                            else 0xFF9146FF.toInt()
                        ),
                        ts, sb.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                val start = sb.length
                sb.append(line.author)
                sb.setSpan(
                    ForegroundColorSpan(OvCrimson),
                    start, sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start, sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.append(": ").append(line.text).append("\n")
            }
        }
        text.text = sb
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // "LIVE ON": end the stream on one platform and keep the others going.
    private fun renderTargets() {
        val box = targetsBox ?: return
        box.removeAllViews()
        val ts = CaptureState.liveTargets
        if (ts.size < 2) return
        box.addView(
            label("LIVE ON (tap END to leave one platform)", 10f, OvMuted)
                .apply { setPadding(0, dp(8), 0, dp(2)) }
        )
        for (t in ts) {
            val rowView = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rowView.addView(
                label(t.name, 12f, Color.WHITE),
                LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            val sure = confirmTarget == t.id
            val b = pill(if (sure) "SURE?" else "END").apply {
                if (sure) paint(this, OvCrimson)
                setOnClickListener {
                    if (confirmTarget == t.id) {
                        confirmTarget = -1
                        CaptureService.endTarget(t.id)
                    } else {
                        confirmTarget = t.id
                        android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed({
                                if (confirmTarget == t.id) {
                                    confirmTarget = -1
                                    lastTargetsSig = ""
                                    refresh()
                                }
                            }, 3000)
                    }
                    lastTargetsSig = ""
                    refresh()
                }
            }
            rowView.addView(
                b,
                LinearLayout.LayoutParams(
                    dp(64), LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            box.addView(rowView)
        }
    }

    private fun batteryNote(): String {
        return try {
            val i = context.registerReceiver(
                null,
                android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
            )
            val level = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
            if (pct <= 20 && !charging) "   🔋 $pct%" else ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun refresh() {
        val sig = CaptureState.liveTargets
            .joinToString("|") { it.id.toString() + it.name } + confirmTarget
        if (sig != lastTargetsSig) {
            lastTargetsSig = sig
            renderTargets()
        }
        header?.text = (if (CaptureState.live) "● LIVE" else "● REC") +
            (if (LiveChat.available) "   👁 ${LiveChat.viewers}" else "") +
            batteryNote() +
            (if (LiveChat.available && LiveChat.staleSeconds > 30)
                "   ⚠ chat ${LiveChat.staleSeconds}s"
            else if (LiveChat.available && LiveChat.status.isNotBlank())
                "   ⚠ chat" else "") +
            (when (CaptureState.saverMode) {
                "start" -> "   ⏸ START SCREEN"
                "pause" -> "   ⏸ PAUSED"
                "end" -> "   ⏹ ENDING"
                else -> ""
            })

        if (LiveChat.version != lastChatVersion) {
            lastChatVersion = LiveChat.version
            renderChat()
        }

        gameMute?.text = if (CaptureState.gameMuted) "MUTED" else "MUTE"
        micMute?.text = if (CaptureState.micMuted) "MUTED" else "MUTE"
        friendsMute?.text = if (CaptureState.friendsMuted) "MUTED" else "MUTE"
        musicMute?.text = if (CaptureState.musicMuted) "MUTED" else "MUTE"

        val mode = CaptureState.saverMode
        saverStatus?.text = when (mode) {
            "start" -> "Viewers see your START screen."
            "pause" -> "Paused: viewers see your PAUSE screen."
            "end" -> "Ending the stream..."
            else -> "Viewers see your screen."
        }
        val sb = saverButton
        if (sb != null) {
            sb.visibility = if (mode == "end") View.GONE else View.VISIBLE
            sb.text = when (mode) {
                "start" -> "START STREAM (HIDE SCREENSAVER)"
                "pause" -> "RESUME"
                else -> "PAUSE STREAM"
            }
            paint(sb, if (mode == "none") OvDark else OvCrimson)
        }
        saverButton2?.visibility =
            if (mode == "none") View.VISIBLE else View.GONE

        if (!seeking) {
            gameSeek?.progress = (CaptureState.gameVolume * 100).toInt()
            micSeek?.progress = (CaptureState.micVolume * 100).toInt()
            friendsSeek?.progress = (CaptureState.friendsVolume * 100).toInt()
            musicSeek?.progress = (CaptureState.musicVolume * 100).toInt()
        }

        val a = CaptureState.overlayOpacity.coerceIn(0.2f, 0.8f)
        if (abs(a - appliedAlpha) > 0.005f) applyAlpha()
        if (!seeking) {
            opacitySeek?.progress = Math.round(a * 100) - 20
        }

        if (!confirmEnd) endButton?.text = endLabel()
    }

    fun hide() {
        shown = false
        handler.removeCallbacksAndMessages(null)
        try {
            root?.let { wm.removeView(it) }
        } catch (e: Exception) {
            // already removed
        }
        try {
            handle?.let { wm.removeView(it) }
        } catch (e: Exception) {
            // already removed
        }
        root = null
        handle = null
    }
}
