package com.hexrush.hexcast

import android.app.Activity
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class ChannelInfo(
    val title: String,
    val subscribers: String,
    val videos: String,
    val views: String
)

class YouTubeAuthManager(
    private val activity: ComponentActivity
) {

    companion object {
        // Manage the YouTube account (needed to create livestreams).
        private const val YOUTUBE_SCOPE =
            "https://www.googleapis.com/auth/youtube.force-ssl"
        private const val PREFS = "hexcast_auth"
        private const val KEY_CONNECTED = "youtube_connected"
    }

    var status by mutableStateOf("Not connected")
        private set

    var accessToken by mutableStateOf<String?>(null)
        private set

    var channel by mutableStateOf<ChannelInfo?>(null)
        private set

    private var retriedAfterReset = false

    private val prefs =
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val authorizationClient =
        Identity.getAuthorizationClient(activity)

    private val authorizationLauncher =
        activity.registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->

            if (result.resultCode != Activity.RESULT_OK) {
                status = "Authorization cancelled"
                return@registerForActivityResult
            }

            val data = result.data
            if (data == null) {
                status = "Authorization returned no data"
                return@registerForActivityResult
            }

            try {
                val authorizationResult =
                    authorizationClient.getAuthorizationResultFromIntent(data)
                handleAuthorizationSuccess(authorizationResult)
            } catch (e: ApiException) {
                accessToken = null
                channel = null
                status = "Authorization failed: ${e.statusCode}"
            }
        }

    private fun buildRequest(): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(YOUTUBE_SCOPE)))
            .build()

    init {
        if (prefs.getBoolean(KEY_CONNECTED, false)) {
            status = "Reconnecting..."
            authorizationClient
                .authorize(buildRequest())
                .addOnSuccessListener(activity) { result ->
                    if (result.hasResolution()) {
                        prefs.edit().putBoolean(KEY_CONNECTED, false).apply()
                        status = "Not connected"
                    } else {
                        handleAuthorizationSuccess(result)
                    }
                }
                .addOnFailureListener(activity) {
                    status = "Not connected"
                }
        }
    }

    fun connect(isRetry: Boolean = false) {
        if (!isRetry) retriedAfterReset = false
        status = "Connecting..."

        authorizationClient
            .authorize(buildRequest())
            .addOnSuccessListener(activity) { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent == null) {
                        status = "Authorization unavailable"
                        return@addOnSuccessListener
                    }
                    try {
                        authorizationLauncher.launch(
                            IntentSenderRequest.Builder(
                                pendingIntent.intentSender
                            ).build()
                        )
                    } catch (e: Exception) {
                        status = "Unable to open authorization"
                    }
                } else {
                    handleAuthorizationSuccess(result)
                }
            }
            .addOnFailureListener(activity) { error ->
                status = "Connection failed: ${
                    error.localizedMessage ?: "Unknown error"
                }"
            }
    }

    // Removes Google Play services' cached copy of a token.
    private fun clearCachedToken(token: String) {
        try {
            GoogleAuthUtil.clearToken(activity, token)
        } catch (e: Exception) {
            // best effort
        }
    }

    // Gets a fresh token (clearing a cached dead one first).
    // onDone runs on the UI thread with null if it could not be refreshed.
    fun refreshAccessToken(oldToken: String?, onDone: (String?) -> Unit) {
        Thread {
            if (oldToken != null) clearCachedToken(oldToken)

            activity.runOnUiThread {
                // Not tied to the activity: while you are in a game the
                // app is in the background, and activity-bound listeners
                // would never fire (so a long stream could not be ended).
                Identity.getAuthorizationClient(activity.applicationContext)
                    .authorize(buildRequest())
                    .addOnSuccessListener { result ->
                        val fresh = result.accessToken
                        if (!result.hasResolution() && !fresh.isNullOrBlank()) {
                            accessToken = fresh
                            onDone(fresh)
                        } else {
                            onDone(null)
                        }
                    }
                    .addOnFailureListener {
                        onDone(null)
                    }
            }
        }.start()
    }

    fun disconnect() {
        val token = accessToken
        if (token == null) {
            status = "Not connected"
            return
        }

        status = "Disconnecting..."

        Thread {
            var code = -1
            try {
                val conn = URL("https://oauth2.googleapis.com/revoke")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty(
                    "Content-Type",
                    "application/x-www-form-urlencoded"
                )
                val body = "token=" + URLEncoder.encode(token, "UTF-8")
                conn.outputStream.use { it.write(body.toByteArray()) }
                code = conn.responseCode
                conn.disconnect()
            } catch (e: Exception) {
                code = -1
            }

            if (code == 200 || code == 400) {
                clearCachedToken(token)
            }

            activity.runOnUiThread {
                if (code == 200 || code == 400) {
                    accessToken = null
                    channel = null
                    prefs.edit().putBoolean(KEY_CONNECTED, false).apply()
                    status = "Not connected"
                } else {
                    status = "Disconnect failed (code $code). Check internet."
                }
            }
        }.start()
    }

    private fun handleAuthorizationSuccess(result: AuthorizationResult) {
        val token = result.accessToken

        if (token.isNullOrBlank()) {
            accessToken = null
            channel = null
            status = "No access token received"
            return
        }

        status = "Verifying connection..."
        verifyToken(token)
    }

    private fun formatCount(raw: String?): String {
        val n = raw?.toLongOrNull() ?: return "-"
        return when {
            n >= 1_000_000_000L ->
                String.format(Locale.US, "%.1fB", n / 1_000_000_000.0)
            n >= 1_000_000L ->
                String.format(Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 1_000L ->
                String.format(Locale.US, "%.1fK", n / 1_000.0)
            else -> n.toString()
        }
    }

    // Proves the token really works by asking YouTube for the user's channel,
    // and reads the channel name and statistics at the same time.
    private fun verifyToken(token: String) {
        Thread {
            var code = -1
            var info: ChannelInfo? = null

            try {
                val conn = URL(
                    "https://www.googleapis.com/youtube/v3/channels" +
                        "?part=snippet,statistics&mine=true"
                ).openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("Authorization", "Bearer $token")

                code = conn.responseCode
                val stream =
                    if (code in 200..299) conn.inputStream else conn.errorStream
                val text =
                    stream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()

                if (code == 200) {
                    val items = JSONObject(text).optJSONArray("items")
                    if (items != null && items.length() > 0) {
                        val item = items.getJSONObject(0)
                        val name = item
                            .getJSONObject("snippet")
                            .optString("title")
                        val stats = item.optJSONObject("statistics")
                        val hidden =
                            stats?.optBoolean("hiddenSubscriberCount", false)
                                ?: false

                        info = ChannelInfo(
                            title = name,
                            subscribers = if (hidden) "Hidden"
                            else formatCount(stats?.optString("subscriberCount")),
                            videos = formatCount(stats?.optString("videoCount")),
                            views = formatCount(stats?.optString("viewCount"))
                        )
                    }
                }
            } catch (e: Exception) {
                code = -1
            }

            if (code == 401) {
                clearCachedToken(token)
            }

            val finalInfo = info

            activity.runOnUiThread {
                when (code) {
                    200 -> {
                        accessToken = token
                        channel = finalInfo
                        prefs.edit().putBoolean(KEY_CONNECTED, true).apply()
                        status = if (finalInfo == null)
                            "Connected (no YouTube channel found)"
                        else
                            "Connected - ${finalInfo.title}"
                    }
                    401 -> {
                        accessToken = null
                        channel = null
                        prefs.edit().putBoolean(KEY_CONNECTED, false).apply()
                        if (!retriedAfterReset) {
                            retriedAfterReset = true
                            connect(true)
                        } else {
                            status = "Access expired or revoked. " +
                                "Tap connect again."
                        }
                    }
                    403 -> {
                        accessToken = null
                        channel = null
                        status = "YouTube refused access (403). Is YouTube " +
                            "Data API v3 enabled in Google Cloud?"
                    }
                    else -> {
                        accessToken = null
                        channel = null
                        status = "Could not verify connection (code $code)"
                    }
                }
            }
        }.start()
    }
}
