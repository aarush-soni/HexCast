package com.hexrush.hexcast

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// What happened with each extra destination (Twitch, Kick...) during the
// last stream. Saved on the phone so you can read it after the stream.
object StreamReport {

    var text by mutableStateOf("")
        private set

    private val main = Handler(Looper.getMainLooper())

    fun load(context: Context) {
        if (text.isEmpty()) {
            text = context.getSharedPreferences(
                "hexcast_stream", Context.MODE_PRIVATE
            ).getString("last_report", "") ?: ""
        }
    }

    private fun save(context: Context, s: String) {
        context.applicationContext.getSharedPreferences(
            "hexcast_stream", Context.MODE_PRIVATE
        ).edit().putString("last_report", s).apply()
    }

    // Starts a new report (any thread).
    fun set(context: Context, s: String) {
        main.post { text = s }
        save(context, s)
    }

    // Adds a line to the current report (any thread).
    fun append(context: Context, line: String) {
        main.post {
            text = if (text.isEmpty()) line else text + "\n" + line
            save(context, text)
        }
    }

    // Checks that a destination accepts the connection, without streaming.
    fun test(d: Destination, onDone: (String) -> Unit) {
        Thread {
            val msg = try {
                val p = RtmpPublisher(d.url, d.key)
                p.connect(1280, 720, 30, 2500)
                Thread.sleep(2000)
                val ok = p.isConnected()
                p.close()
                if (ok) "${d.name}: connected and the key was accepted."
                else "${d.name}: connected, but the server closed it " +
                    "right away."
            } catch (e: Exception) {
                "${d.name}: failed - " +
                    (e.localizedMessage ?: e.javaClass.simpleName)
            }
            main.post { onDone(msg) }
        }.start()
    }
}
