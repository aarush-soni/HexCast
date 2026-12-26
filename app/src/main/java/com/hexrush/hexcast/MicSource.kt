package com.hexrush.hexcast

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build

// Which microphone HexCast listens to: the phone's own, a wired headset,
// a Bluetooth headset, or whatever Android picks (automatic).
object MicSource {
    const val AUTO = "auto"
    const val PHONE = "phone"
    const val WIRED = "wired"
    const val BLUETOOTH = "bluetooth"

    private const val PREFS = "hexcast_stream"
    private const val KEY = "mic_source"

    @Volatile
    private var btActive = false

    fun choice(c: Context): String =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, AUTO) ?: AUTO

    fun setChoice(c: Context, v: String) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, v).apply()
    }

    fun label(choice: String): String = when (choice) {
        PHONE -> "Phone"
        WIRED -> "Wired"
        BLUETOOTH -> "Bluetooth"
        else -> "Automatic"
    }

    private fun matches(choice: String, d: AudioDeviceInfo): Boolean {
        val t = d.type
        return when (choice) {
            PHONE -> t == AudioDeviceInfo.TYPE_BUILTIN_MIC
            WIRED -> t == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                t == AudioDeviceInfo.TYPE_USB_HEADSET ||
                t == AudioDeviceInfo.TYPE_USB_DEVICE
            BLUETOOTH -> t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 &&
                    t == AudioDeviceInfo.TYPE_BLE_HEADSET)
            else -> false
        }
    }

    fun find(c: Context, choice: String): AudioDeviceInfo? {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { matches(choice, it) }
    }

    fun isAvailable(c: Context, choice: String): Boolean =
        choice == AUTO || find(c, choice) != null

    // Points the microphone recorder at the chosen device. Returns a short
    // note for the capture summary ("" when automatic).
    fun apply(c: Context, rec: AudioRecord): String {
        val choice = choice(c)
        if (choice == AUTO) return ""
        val name = label(choice)
        val dev = find(c, choice)
            ?: return "$name mic not connected, using automatic"
        return try {
            if (choice == BLUETOOTH) startBluetooth(c)
            if (rec.setPreferredDevice(dev)) name
            else "could not use the $name mic, using automatic"
        } catch (e: Exception) {
            "could not use the $name mic (" +
                (e.localizedMessage ?: "error") + ")"
        }
    }

    private fun startBluetooth(c: Context) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31) {
            if (c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw SecurityException("Bluetooth permission not granted")
            }
            val comm = am.availableCommunicationDevices
                .firstOrNull { matches(BLUETOOTH, it) }
            if (comm != null) am.setCommunicationDevice(comm)
        } else {
            @Suppress("DEPRECATION")
            am.startBluetoothSco()
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = true
        }
        btActive = true
    }

    // Lets go of any Bluetooth call route we asked for.
    fun release(c: Context) {
        if (!btActive) return
        btActive = false
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= 31) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
            }
        } catch (e: Exception) {
            // ignore
        }
    }
}
