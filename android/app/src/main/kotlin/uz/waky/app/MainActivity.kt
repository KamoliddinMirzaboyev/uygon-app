package uz.waky.app

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.SoundPool
import android.app.AlarmManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.net.Uri
import java.io.File
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var soundPool: SoundPool? = null
    private var tickId = 0
    private var previewPlayer: MediaPlayer? = null
    private var previewRingtone: Ringtone? = null

    override fun onPause() {
        stopPreview()
        super.onPause()
    }

    override fun onDestroy() {
        stopPreview()
        soundPool?.release()
        soundPool = null
        super.onDestroy()
    }

    private fun stopPreview() {
        try {
            previewPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.reset()
                it.release()
            }
        } catch (_: Exception) {}
        previewPlayer = null

        try {
            previewRingtone?.stop()
        } catch (_: Exception) {}
        previewRingtone = null
    }

    private fun playPreview(type: String?, value: String?) {
        stopPreview()
        try {
            when (type) {
                "system" -> {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    if (uri != null) {
                        playUri(uri)
                    }
                }
                "uri" -> {
                    if (!value.isNullOrEmpty()) {
                        playUri(Uri.parse(value))
                    }
                }
                "asset" -> {
                    if (!value.isNullOrEmpty()) {
                        val assetPath = "flutter_assets/assets/sounds/$value.wav"
                        val tempFile = File(cacheDir, "preview_sound.wav")
                        assets.open(assetPath).use { input ->
                            tempFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        playFilePath(tempFile.absolutePath)
                    }
                }
                "file" -> {
                    if (!value.isNullOrEmpty()) {
                        val file = if (value.startsWith("/")) {
                            File(value)
                        } else {
                            File(filesDir.parent, "app_flutter/$value")
                        }
                        if (file.exists()) {
                            playFilePath(file.absolutePath)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun playUri(uri: Uri) {
        val player = MediaPlayer()
        try {
            player.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(applicationContext, uri)
                isLooping = true
                prepare()
                start()
            }
            previewPlayer = player
        } catch (_: Exception) {
            runCatching { player.release() }
            try {
                previewRingtone = RingtoneManager.getRingtone(applicationContext, uri)?.apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        isLooping = true
                    }
                    play()
                }
            } catch (_: Exception) {}
        }
    }

    private fun playFilePath(path: String) {
        val player = MediaPlayer()
        try {
            player.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(path)
                isLooping = true
                prepare()
                start()
            }
            previewPlayer = player
        } catch (_: Exception) {
            runCatching { player.release() }
        }
    }

    private fun openAppDetailsSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun startSettingsActivity(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        // Low-latency "ratchet" tick for the time wheel (SoundPool, UI sound
        // usage so it follows the media/touch volume, not the alarm volume).
        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
            .also { tickId = it.load(this, R.raw.tick, 1) }

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "uz.waky.app/feedback")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "tick" -> {
                        val rate = (call.argument<Double>("rate") ?: 1.0).toFloat()
                        soundPool?.play(tickId, 1f, 1f, 1, 0, rate)
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            }

        // Battery-optimisation state without the restricted
        // REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission: we only open the
        // system settings list and read the state.
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "uz.waky.app/system")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "batteryUnrestricted" -> {
                        val pm = getSystemService(POWER_SERVICE) as PowerManager
                        result.success(pm.isIgnoringBatteryOptimizations(packageName))
                    }
                    "canScheduleExact" -> {
                        val am = getSystemService(ALARM_SERVICE) as AlarmManager
                        result.success(
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                                am.canScheduleExactAlarms()
                        )
                    }
                    "openExactAlarmSettings" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            startSettingsActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                    .setData(Uri.parse("package:$packageName"))
                            )
                        }
                        result.success(null)
                    }
                    "openBatterySettings", "openSystemSettings" -> {
                        startSettingsActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        )
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "uz.waky.app/ringtones")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    // [{title, uri}] of the phone's alarm + ringtone sounds.
                    "list" -> {
                        try {
                            val manager = RingtoneManager(this).apply {
                                setType(RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE)
                            }
                            val out = mutableListOf<Map<String, String>>()
                            manager.cursor?.use { c ->
                                while (c.moveToNext()) {
                                    val uri = manager.getRingtoneUri(c.position)?.toString()
                                        ?: continue
                                    val title = c.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                                        ?.takeIf { it.isNotBlank() }
                                        ?: "Ringtone"
                                    out.add(mapOf(
                                        "title" to title,
                                        "uri" to uri,
                                    ))
                                }
                            }
                            result.success(out)
                        } catch (e: Exception) {
                            result.error("list_failed", e.message, null)
                        }
                    }
                    // The alarm service plays plain file paths, so copy the
                    // chosen sound into app_flutter/ringtones and return the
                    // path relative to it.
                    "copy" -> {
                        try {
                            val uriArg = call.argument<String>("uri")
                                ?: throw IllegalArgumentException("Missing uri")
                            val rawName = call.argument<String>("name")
                                ?: throw IllegalArgumentException("Missing name")
                            val safeName = File(rawName).name
                            if (safeName.isEmpty()) {
                                throw IllegalArgumentException("Invalid file name")
                            }
                            val uri = Uri.parse(uriArg)
                            val dir = File(filesDir.parent, "app_flutter/ringtones").apply { mkdirs() }
                            val target = File(dir, safeName)
                            val stream = contentResolver.openInputStream(uri)
                                ?: throw IllegalStateException("Cannot open ringtone stream")
                            stream.use { input ->
                                target.outputStream().use { input.copyTo(it) }
                            }
                            result.success("ringtones/$safeName")
                        } catch (e: Exception) {
                            result.error("copy_failed", e.message, null)
                        }
                    }
                    "play" -> {
                        val type = call.argument<String>("type")
                        val value = call.argument<String>("value")
                        playPreview(type, value)
                        result.success(null)
                    }
                    "stop" -> {
                        stopPreview()
                        result.success(null)
                    }
                    "isPlaying" -> {
                        val playing = (previewPlayer?.isPlaying == true) || (previewRingtone?.isPlaying == true)
                        result.success(playing)
                    }
                    else -> result.notImplemented()
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "uz.waky.app/protection")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "isActive" -> result.success(false)
                    "enable" -> result.success(null)
                    "disable" -> result.success(false)
                    else -> result.notImplemented()
                }
            }
    }
}
