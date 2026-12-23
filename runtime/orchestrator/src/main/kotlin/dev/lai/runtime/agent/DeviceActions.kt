package dev.lai.runtime.agent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Executes LAI's device tools with ordinary, permission-light Android APIs.
 *
 * Arguments reach this class only after [ToolCallParser] validated them against fixed enums and
 * ranges and after the user approved the call, so every method maps one validated value to one
 * fixed platform call: there is no free-form intent, URI, extra or command anywhere here.
 * Clock actions open the user's own clock app (no silent alarm writing), and settings pages are
 * a closed list of public screens.
 */
class DeviceActions(context: Context) {
    private val app = context.applicationContext

    fun status(): JsonObject {
        val battery = app.getSystemService(BatteryManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        val stat = StatFs(app.filesDir.absolutePath)
        return buildJsonObject {
            battery?.let {
                put("batteryPercent", it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                put("charging", it.isCharging)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null) {
                put("thermal", ThermalStatusNames.name(power.currentThermalStatus))
            }
            power?.let { put("batterySaver", it.isPowerSaveMode) }
            put("freeStorageMb", stat.availableBytes / (1024 * 1024))
            put("uptimeMinutes", SystemClock.elapsedRealtime() / 60_000)
        }
    }

    fun openSettings(page: String): String {
        val action = SETTINGS_ACTIONS[page] ?: error("Unsupported settings page")
        launch(Intent(action))
        return "Opened $page settings"
    }

    fun setTimer(seconds: Int, label: String?): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        label?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        launch(intent)
        return "Timer sent to the clock app"
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        label?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        launch(intent)
        return "Alarm sent to the clock app"
    }

    fun setTorch(on: Boolean): String {
        val camera = app.getSystemService(CameraManager::class.java) ?: error("No camera service")
        val id = camera.cameraIdList.firstOrNull { cameraId ->
            camera.getCameraCharacteristics(cameraId).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: error("This phone has no flashlight")
        camera.setTorchMode(id, on)
        return if (on) "Flashlight on" else "Flashlight off"
    }

    fun setVolume(stream: String, percent: Int): String {
        val audio = app.getSystemService(AudioManager::class.java) ?: error("No audio service")
        val type = STREAMS[stream] ?: error("Unsupported volume stream")
        val max = audio.getStreamMaxVolume(type)
        val level = (max * percent + 50) / 100
        // Changing ring or notification volume while Do Not Disturb is on throws; report it plainly.
        try {
            audio.setStreamVolume(type, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
        } catch (error: SecurityException) {
            error("Do Not Disturb prevents changing this volume")
        }
        return "Volume set to $percent%"
    }

    fun mediaControl(action: String): String {
        val audio = app.getSystemService(AudioManager::class.java) ?: error("No audio service")
        val code = MEDIA_KEYS[action] ?: error("Unsupported media action")
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Sent $action"
    }

    private fun launch(intent: Intent) {
        try {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: ActivityNotFoundException) {
            error("No app on this phone can handle this action")
        }
    }



    private companion object {
        val SETTINGS_ACTIONS = mapOf(
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "notifications" to "android.settings.NOTIFICATION_SETTINGS",
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "date" to Settings.ACTION_DATE_SETTINGS,
            "language" to Settings.ACTION_LOCALE_SETTINGS,
            "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "security" to Settings.ACTION_SECURITY_SETTINGS,
        )
        val STREAMS = mapOf(
            "media" to AudioManager.STREAM_MUSIC,
            "ring" to AudioManager.STREAM_RING,
            "alarm" to AudioManager.STREAM_ALARM,
            "notification" to AudioManager.STREAM_NOTIFICATION,
        )
        val MEDIA_KEYS = mapOf(
            "play" to KeyEvent.KEYCODE_MEDIA_PLAY,
            "pause" to KeyEvent.KEYCODE_MEDIA_PAUSE,
            "play_pause" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "next" to KeyEvent.KEYCODE_MEDIA_NEXT,
            "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
    }
}

/**
 * PowerManager thermal-status names for device.status output. Anything at or
 * beyond CRITICAL (including EMERGENCY/SHUTDOWN and unknown future values)
 * reports as "critical" — the safe direction for a status string.
 */
internal object ThermalStatusNames {
    fun name(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "normal"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "severe"
        else -> "critical"
    }
}
