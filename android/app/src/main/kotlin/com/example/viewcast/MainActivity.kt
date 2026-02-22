package com.example.viewcast

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

class MainActivity : FlutterActivity() {
    private val SCREEN_CHANNEL = "com.example.viewcast/screen"
    private val SETTINGS_CHANNEL = "com.example.viewcast/settings"
    private val REQUEST_CODE_SCREEN_CAPTURE = 1000
    private val REQUEST_CODE_AUDIO_PERMISSION = 1001
    private val REQUEST_CODE_OVERLAY_PERMISSION = 1002
    
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private lateinit var sharedPreferences: SharedPreferences
    private var pendingResult: MethodChannel.Result? = null
    private var pendingSettings: Map<String, Any>? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        sharedPreferences = getSharedPreferences("viewcast_settings", Context.MODE_PRIVATE)
        
        // Screen recording method channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, SCREEN_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "start" -> {
                    pendingResult = result
                    pendingSettings = call.arguments as? Map<String, Any>
                    startScreenCapture()
                }
                "pause" -> {
                    pauseRecording(result)
                }
                "resume" -> {
                    resumeRecording(result)
                }
                "stop" -> {
                    stopRecording(result)
                }
                "checkPermissions" -> {
                    result.success("Permissions OK")
                }
                "hasOverlayPermission" -> {
                    val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                        Settings.canDrawOverlays(this)
                    else true
                    result.success(hasPermission)
                }
                "requestOverlayPermission" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                        pendingResult = result
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        startActivityForResult(intent, REQUEST_CODE_OVERLAY_PERMISSION)
                    } else {
                        result.success(true)
                    }
                }
                "getVideoDirectory" -> {
                    val videoDir = getExternalFilesDir(null)?.absolutePath
                    result.success(videoDir)
                }
                "playVideo" -> {
                    val path = call.argument<String>("path")
                    if (path != null) {
                        try {
                            val file = File(path)
                            val uri = FileProvider.getUriForFile(
                                this,
                                "${applicationContext.packageName}.fileprovider",
                                file
                            )
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(intent)
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("PLAY_ERROR", "Failed to open video: ${e.message}", null)
                        }
                    } else {
                        result.error("INVALID_PATH", "No video path provided", null)
                    }
                }
                "shareVideo" -> {
                    val path = call.argument<String>("path")
                    if (path != null) {
                        try {
                            val file = File(path)
                            val uri = FileProvider.getUriForFile(
                                this,
                                "${applicationContext.packageName}.fileprovider",
                                file
                            )
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(intent, "Share Video"))
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("SHARE_ERROR", "Failed to share video: ${e.message}", null)
                        }
                    } else {
                        result.error("INVALID_PATH", "No video path provided", null)
                    }
                }
                else -> {
                    result.notImplemented()
                }
            }
        }
        
        // Settings method channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, SETTINGS_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getSettings" -> {
                    val settings = sharedPreferences.getString("settings", null)
                    result.success(settings)
                }
                "saveSettings" -> {
                    val settings = call.argument<String>("settings")
                    sharedPreferences.edit().putString("settings", settings).apply()
                    result.success(true)
                }
                else -> {
                    result.notImplemented()
                }
            }
        }
    }

    private fun startScreenCapture() {
        // Check if audio permission is needed and granted
        val audioEnabled = pendingSettings?.get("audioEnabled") as? Boolean ?: false
        
        if (audioEnabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            val hasAudioPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            
            if (!hasAudioPermission) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    REQUEST_CODE_AUDIO_PERMISSION
                )
                return
            }
        }
        
        // Proceed with screen capture permission
        val captureIntent = mediaProjectionManager.createScreenCaptureIntent()
        startActivityForResult(captureIntent, REQUEST_CODE_SCREEN_CAPTURE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        
        if (requestCode == REQUEST_CODE_AUDIO_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // Audio permission granted, proceed with screen capture
                startScreenCapture()
            } else {
                pendingResult?.error(
                    "AUDIO_PERMISSION_DENIED",
                    "Microphone permission is required when audio recording is enabled. Please enable it in Settings or disable audio recording.",
                    null
                )
                pendingResult = null
                pendingSettings = null
            }
        }
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == REQUEST_CODE_SCREEN_CAPTURE) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                // Start the foreground service with the permission data and settings
                val serviceIntent = Intent(this, ScreenRecordService::class.java).apply {
                    action = ScreenRecordService.ACTION_START
                    putExtra("resultCode", resultCode)
                    putExtra("data", data)
                    
                    // Pass settings
                    pendingSettings?.let { settings ->
                        putExtra("resolution", settings["resolution"] as? String ?: "Original")
                        putExtra("bitrate", settings["bitrate"] as? Int ?: 5000000)
                        putExtra("frameRate", settings["frameRate"] as? Int ?: 30)
                        putExtra("audioEnabled", settings["audioEnabled"] as? Boolean ?: false)
                    }
                }
                
                try {
                    // Use startForegroundService for Android 8.0+
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    pendingResult?.success(true)
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "Failed to start service: ${e.message}", e)
                    pendingResult?.error("SERVICE_ERROR", "Failed to start recording service: ${e.message}", null)
                }
            } else {
                android.util.Log.w("MainActivity", "Screen capture permission denied by user")
                pendingResult?.error("PERMISSION_DENIED", "You must allow screen recording to use this feature. Please try again and tap 'Start now' on the permission dialog.", null)
            }
            pendingResult = null
            pendingSettings = null
        }

        if (requestCode == REQUEST_CODE_OVERLAY_PERMISSION) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                pendingResult?.success(true)
            } else {
                pendingResult?.success(false)
            }
            pendingResult = null
        }
    }

    private fun pauseRecording(result: MethodChannel.Result) {
        val serviceIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_PAUSE
        }
        startService(serviceIntent)
        result.success(true)
    }

    private fun resumeRecording(result: MethodChannel.Result) {
        val serviceIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_RESUME
        }
        startService(serviceIntent)
        result.success(true)
    }

    private fun stopRecording(result: MethodChannel.Result) {
        val serviceIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_STOP
        }
        stopService(serviceIntent)
        
        // Wait a moment for the service to save the path, then retrieve it
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val prefs = getSharedPreferences("screen_record_prefs", Context.MODE_PRIVATE)
            val videoPath = prefs.getString("last_video_path", null)
            
            if (videoPath != null) {
                result.success(videoPath)
            } else {
                result.error("NO_VIDEO", "No video path found", null)
            }
        }, 500) // Wait 500ms for service to finish
    }
}
