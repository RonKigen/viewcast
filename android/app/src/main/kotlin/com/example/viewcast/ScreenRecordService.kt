package com.example.viewcast

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import java.io.File

class ScreenRecordService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoFilePath: String? = null

    // ===== MediaRecorder path (video-only or fallback MIC audio on < Android 10) =====
    private var mediaRecorder: MediaRecorder? = null

    // ===== MediaCodec path (internal audio capture, Android 10+) =====
    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var mediaMuxer: MediaMuxer? = null
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    @Volatile private var muxerStarted = false
    private var numTracksAdded = 0
    private val muxerLock = Object()

    // Threading for MediaCodec path
    private var videoDrainThread: Thread? = null
    private var audioCaptureThread: Thread? = null
    @Volatile private var isEncoding = false

    // Pause support for MediaCodec path
    @Volatile private var totalPausedDurationUs = 0L
    private var pauseStartTimeUs = 0L

    // Screen dimensions
    private var screenWidth = 0
    private var screenHeight = 0
    private var screenDensity = 0

    // Settings
    private var resolution = "Original"
    private var bitrate = 5000000
    private var frameRate = 30
    private var audioEnabled = false
    private var useInternalAudio = false

    @Volatile private var isPaused = false
    private var isRecording = false
    @Volatile private var isStopping = false

    companion object {
        private const val TAG = "ScreenRecordService"
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "screen_record_channel"
        private const val PREFS_NAME = "screen_record_prefs"
        private const val KEY_LAST_VIDEO_PATH = "last_video_path"

        private const val AUDIO_SAMPLE_RATE = 44100
        private const val AUDIO_CHANNEL_COUNT = 2
        private const val AUDIO_BIT_RATE = 128000

        const val ACTION_START = "START"
        const val ACTION_PAUSE = "PAUSE"
        const val ACTION_RESUME = "RESUME"
        const val ACTION_STOP = "STOP"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // MUST call startForeground immediately on Android 8.0+
        val notification = createNotification("Initializing...")
        startForeground(NOTIFICATION_ID, notification)

        intent?.let {
            when (it.action) {
                ACTION_START -> {
                    val resultCode = it.getIntExtra("resultCode", -1)
                    val data = it.getParcelableExtra<Intent>("data")

                    resolution = it.getStringExtra("resolution") ?: "Original"
                    bitrate = it.getIntExtra("bitrate", 5000000)
                    frameRate = it.getIntExtra("frameRate", 30)
                    audioEnabled = it.getBooleanExtra("audioEnabled", false)

                    Log.d(TAG, "Service started: resultCode=$resultCode, resolution=$resolution, audio=$audioEnabled")

                    if (resultCode == Activity.RESULT_OK && data != null) {
                        startRecording(resultCode, data)
                    } else {
                        Log.e(TAG, "Invalid data: resultCode=$resultCode, data=$data")
                        stopSelf()
                    }
                }
                ACTION_PAUSE -> pauseRecording()
                ACTION_RESUME -> resumeRecording()
                ACTION_STOP -> {
                    // Stop recording BEFORE stopSelf() so MediaProjection
                    // is still alive during MediaRecorder cleanup
                    stopRecording()
                    stopSelf()
                }
                else -> Log.w(TAG, "Unknown action: ${it.action}")
            }
        } ?: run {
            Log.w(TAG, "Null intent")
            stopSelf()
        }

        return START_STICKY
    }

    private fun getRecordingDimensions(): Pair<Int, Int> {
        return when (resolution) {
            "1080p" -> Pair(1920, 1080)
            "720p" -> Pair(1280, 720)
            "480p" -> Pair(854, 480)
            else -> Pair(screenWidth, screenHeight)
        }
    }

    // ============================
    // Recording Start
    // ============================

    private fun startRecording(resultCode: Int, data: Intent) {
        try {
            val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, data)

            // Register callback BEFORE createVirtualDisplay (required on Android 14+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.d(TAG, "MediaProjection stopped by system")
                        stopRecording()
                        stopSelf()
                    }
                }, Handler(Looper.getMainLooper()))
            }

            // Use internal audio capture on Android 10+ when audio is enabled
            useInternalAudio = audioEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

            if (useInternalAudio) {
                try {
                    startWithInternalAudio()
                } catch (e: Exception) {
                    Log.e(TAG, "Internal audio failed, falling back to MIC audio: ${e.message}", e)
                    cleanupMediaCodecResources()
                    useInternalAudio = false
                    startWithMediaRecorder()
                }
            } else {
                startWithMediaRecorder()
            }

            isPaused = false
            isRecording = true
            isStopping = false
            updateNotification("Recording...")
            showFloatingOverlay()
            val audioMode = when {
                useInternalAudio -> "INTERNAL_AUDIO"
                audioEnabled -> "MIC_AUDIO"
                else -> "NO_AUDIO"
            }
            Log.d(TAG, "Recording started: $resolution, ${bitrate / 1000000}Mbps, ${frameRate}fps, audioMode=$audioMode")
        } catch (e: Exception) {
            Log.e(TAG, "Error starting recording: ${e.message}", e)
            stopSelf()
        }
    }

    // ============================
    // Path 1: MediaRecorder (video-only or MIC fallback)
    // ============================

    private fun startWithMediaRecorder() {
        val (width, height) = getRecordingDimensions()
        val videoDir = getExternalFilesDir(null)
        videoFilePath = "${videoDir}/ViewCast_${System.currentTimeMillis()}.mp4"

        mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        mediaRecorder?.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)

            // Always add MIC audio when audio is enabled (fallback or pre-Android 10)
            if (audioEnabled) {
                setAudioSource(MediaRecorder.AudioSource.MIC)
            }

            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(videoFilePath)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(width, height)
            setVideoFrameRate(frameRate)
            setVideoEncodingBitRate(bitrate)

            if (audioEnabled) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(AUDIO_BIT_RATE)
                setAudioSamplingRate(AUDIO_SAMPLE_RATE)
            }

            prepare()
        }

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenRecorder", width, height, screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            mediaRecorder?.surface, null, null
        )

        mediaRecorder?.start()
    }

    // ============================
    // Path 2: MediaCodec + AudioRecord + MediaMuxer (internal audio, Android 10+)
    // ============================

    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun startWithInternalAudio() {
        val (width, height) = getRecordingDimensions()
        val videoDir = getExternalFilesDir(null)
        videoFilePath = "${videoDir}/ViewCast_${System.currentTimeMillis()}.mp4"

        // 1. Create MediaMuxer
        mediaMuxer = MediaMuxer(videoFilePath!!, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        // 2. Setup video encoder (H.264)
        val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

        videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        val inputSurface = videoEncoder!!.createInputSurface()
        videoEncoder!!.start()

        // 3. Setup internal audio capture using AudioPlaybackCaptureConfiguration
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
            .addMatchingUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        Log.d(TAG, "AudioPlaybackCaptureConfiguration created successfully")

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(AUDIO_SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBufferSize = AudioRecord.getMinBufferSize(
            AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )

        audioRecord = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(Math.max(minBufferSize * 4, 16384))
            .build()

        Log.d(TAG, "AudioRecord state: ${audioRecord?.state}, STATE_INITIALIZED=${AudioRecord.STATE_INITIALIZED}")

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            throw IllegalStateException("AudioRecord failed to initialize, state=${audioRecord?.state}")
        }

        // 4. Setup audio encoder (AAC)
        val audioBufferSize = Math.max(minBufferSize * 4, 16384)
        val audioMediaFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNEL_COUNT
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, audioBufferSize)
        }

        audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(audioMediaFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }

        // 5. Create VirtualDisplay targeting the video encoder's input surface
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenRecorder", width, height, screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            inputSurface, null, null
        )

        // 6. Start encoding threads
        isEncoding = true
        totalPausedDurationUs = 0L
        numTracksAdded = 0
        muxerStarted = false
        videoTrackIndex = -1
        audioTrackIndex = -1

        videoDrainThread = Thread({ drainVideoEncoder() }, "VideoDrain").apply { start() }
        audioCaptureThread = Thread({ captureAndEncodeAudio() }, "AudioCapture").apply { start() }

        Log.d(TAG, "Internal audio capture started with MediaCodec + AudioRecord")
    }

    // ============================
    // Video encoder drain thread
    // ============================

    private fun drainVideoEncoder() {
        val bufferInfo = MediaCodec.BufferInfo()

        while (isEncoding) {
            val encoder = videoEncoder ?: break
            val outputIndex: Int
            try {
                outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
            } catch (e: Exception) {
                if (isEncoding) Log.e(TAG, "Video dequeue error: ${e.message}")
                break
            }

            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = encoder.outputFormat
                    Log.d(TAG, "Video format changed: $format")
                    synchronized(muxerLock) {
                        videoTrackIndex = mediaMuxer!!.addTrack(format)
                        numTracksAdded++
                        if (numTracksAdded >= 2) {
                            mediaMuxer!!.start()
                            muxerStarted = true
                            muxerLock.notifyAll()
                        }
                    }
                }
                outputIndex >= 0 -> {
                    val buffer = encoder.getOutputBuffer(outputIndex)
                    if (buffer != null && bufferInfo.size > 0
                        && bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        // Wait for muxer to start
                        synchronized(muxerLock) {
                            while (!muxerStarted && isEncoding) {
                                try { muxerLock.wait(100) } catch (_: InterruptedException) { break }
                            }
                        }

                        if (muxerStarted && !isPaused) {
                            bufferInfo.presentationTimeUs -= totalPausedDurationUs
                            buffer.position(bufferInfo.offset)
                            buffer.limit(bufferInfo.offset + bufferInfo.size)
                            try {
                                mediaMuxer?.writeSampleData(videoTrackIndex, buffer, bufferInfo)
                            } catch (e: Exception) {
                                Log.e(TAG, "Video write error: ${e.message}")
                            }
                        }
                    }

                    encoder.releaseOutputBuffer(outputIndex, false)

                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        Log.d(TAG, "Video EOS received")
                        break
                    }
                }
                // INFO_TRY_AGAIN_LATER — just loop
            }
        }
        Log.d(TAG, "Video drain thread finished")
    }

    // ============================
    // Audio capture + encode thread
    // ============================

    private fun captureAndEncodeAudio() {
        val record = audioRecord ?: return
        val encoder = audioEncoder ?: return

        record.startRecording()
        Log.d(TAG, "AudioRecord recording state: ${record.recordingState}")

        val bufferInfo = MediaCodec.BufferInfo()
        val bufferSize = 8192
        val audioData = ByteArray(bufferSize)
        val bytesPerFrame = AUDIO_CHANNEL_COUNT * 2 // 16-bit PCM = 2 bytes per sample
        var presentationTimeUs = 0L
        var totalBytesRead = 0L

        Log.d(TAG, "Audio capture thread started, bufferSize=$bufferSize")

        while (isEncoding) {
            if (isPaused) {
                // Keep reading to prevent AudioRecord buffer overflow, but discard
                record.read(audioData, 0, bufferSize)
                Thread.sleep(10)
                continue
            }

            // Read audio data from internal audio source
            val bytesRead = record.read(audioData, 0, bufferSize)
            if (bytesRead <= 0) {
                if (bytesRead < 0) Log.w(TAG, "AudioRecord read error: $bytesRead")
                Thread.sleep(10)
                continue
            }

            totalBytesRead += bytesRead
            if (totalBytesRead % (AUDIO_SAMPLE_RATE * 4) < bufferSize) {
                // Log roughly every second
                Log.d(TAG, "Audio captured: ${totalBytesRead / 1024}KB total, last read=$bytesRead bytes")
            }

            // Feed PCM data to AAC encoder
            try {
                val inputIndex = encoder.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val inputBuffer = encoder.getInputBuffer(inputIndex)
                    if (inputBuffer != null) {
                        inputBuffer.clear()
                        inputBuffer.put(audioData, 0, bytesRead)
                        encoder.queueInputBuffer(inputIndex, 0, bytesRead, presentationTimeUs, 0)

                        // Advance presentation time based on sample count
                        val numFrames = bytesRead / bytesPerFrame
                        presentationTimeUs += (numFrames * 1_000_000L) / AUDIO_SAMPLE_RATE
                    }
                }
            } catch (e: Exception) {
                if (isEncoding) Log.e(TAG, "Audio input error: ${e.message}")
                continue
            }

            // Drain encoded audio output
            drainAudioEncoder(encoder, bufferInfo)
        }

        // Signal end of stream
        try {
            val inputIndex = encoder.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                encoder.queueInputBuffer(
                    inputIndex, 0, 0, presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
            // Drain remaining encoded audio
            drainAudioEncoder(encoder, bufferInfo)
        } catch (e: Exception) {
            Log.e(TAG, "Audio EOS error: ${e.message}")
        }

        try {
            record.stop()
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord stop error: ${e.message}")
        }

        Log.d(TAG, "Audio capture thread finished")
    }

    private fun drainAudioEncoder(encoder: MediaCodec, bufferInfo: MediaCodec.BufferInfo) {
        while (true) {
            val outputIndex: Int
            try {
                outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 0)
            } catch (e: Exception) {
                break
            }

            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = encoder.outputFormat
                    Log.d(TAG, "Audio format changed: $format")
                    synchronized(muxerLock) {
                        audioTrackIndex = mediaMuxer!!.addTrack(format)
                        numTracksAdded++
                        if (numTracksAdded >= 2) {
                            mediaMuxer!!.start()
                            muxerStarted = true
                            muxerLock.notifyAll()
                        }
                    }
                }
                outputIndex >= 0 -> {
                    val buffer = encoder.getOutputBuffer(outputIndex)
                    if (buffer != null && bufferInfo.size > 0
                        && bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        synchronized(muxerLock) {
                            while (!muxerStarted && isEncoding) {
                                try { muxerLock.wait(100) } catch (_: InterruptedException) { break }
                            }
                        }

                        if (muxerStarted) {
                            buffer.position(bufferInfo.offset)
                            buffer.limit(bufferInfo.offset + bufferInfo.size)
                            try {
                                mediaMuxer?.writeSampleData(audioTrackIndex, buffer, bufferInfo)
                            } catch (e: Exception) {
                                Log.e(TAG, "Audio write error: ${e.message}")
                            }
                        }
                    }

                    encoder.releaseOutputBuffer(outputIndex, false)

                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        Log.d(TAG, "Audio EOS received")
                        return
                    }
                }
                else -> break // Nothing available
            }
        }
    }

    // ============================
    // Pause / Resume
    // ============================

    private fun pauseRecording() {
        if (isPaused) return

        if (useInternalAudio) {
            // MediaCodec path: track pause time for timestamp adjustment
            pauseStartTimeUs = System.nanoTime() / 1000
            isPaused = true
            updateNotification("Paused")
            updateOverlayState()
            Log.d(TAG, "Recording paused (internal audio)")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // MediaRecorder path
            try {
                mediaRecorder?.pause()
                isPaused = true
                updateNotification("Paused")
                updateOverlayState()
                Log.d(TAG, "Recording paused")
            } catch (e: Exception) {
                Log.e(TAG, "Error pausing: ${e.message}", e)
            }
        }
    }

    private fun resumeRecording() {
        if (!isPaused) return

        if (useInternalAudio) {
            // MediaCodec path: accumulate paused duration for timestamp adjustment
            val pauseDuration = System.nanoTime() / 1000 - pauseStartTimeUs
            totalPausedDurationUs += pauseDuration
            isPaused = false
            updateNotification("Recording...")
            updateOverlayState()
            Log.d(TAG, "Recording resumed, was paused for ${pauseDuration / 1000}ms")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // MediaRecorder path
            try {
                mediaRecorder?.resume()
                isPaused = false
                updateNotification("Recording...")
                updateOverlayState()
                Log.d(TAG, "Recording resumed")
            } catch (e: Exception) {
                Log.e(TAG, "Error resuming: ${e.message}", e)
            }
        }
    }

    // ============================
    // Stop Recording
    // ============================

    override fun onDestroy() {
        super.onDestroy()
        stopRecording()
    }

    private fun stopRecording() {
        // Re-entry guard: prevent double execution from callback
        if (isStopping) return
        isStopping = true

        try {
            if (useInternalAudio) {
                stopMediaCodecRecording()
            } else {
                stopMediaRecorderRecording()
            }

            virtualDisplay?.release()
            virtualDisplay = null

            mediaProjection?.stop()
            mediaProjection = null

            // Save the video path
            videoFilePath?.let { path ->
                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_LAST_VIDEO_PATH, path).apply()

                val file = File(path)
                if (file.exists()) {
                    val scanIntent = Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE)
                    scanIntent.data = android.net.Uri.fromFile(file)
                    sendBroadcast(scanIntent)
                }
            }

            hideFloatingOverlay()
            Log.d(TAG, "Recording stopped. File: $videoFilePath")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping recording: ${e.message}", e)
        } finally {
            isStopping = false
        }
    }

    // ============================
    // Floating Overlay
    // ============================

    private fun showFloatingOverlay() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !android.provider.Settings.canDrawOverlays(this)) {
                Log.w(TAG, "No overlay permission, skipping floating bubble")
                return
            }
            val overlayIntent = Intent(this, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_SHOW
            }
            startService(overlayIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show overlay: ${e.message}", e)
        }
    }

    private fun hideFloatingOverlay() {
        try {
            val overlayIntent = Intent(this, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_HIDE
            }
            startService(overlayIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to hide overlay: ${e.message}", e)
        }
    }

    private fun updateOverlayState() {
        try {
            val overlayIntent = Intent(this, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_UPDATE_STATE
                putExtra("isPaused", isPaused)
            }
            startService(overlayIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update overlay: ${e.message}", e)
        }
    }

    private fun stopMediaRecorderRecording() {
        if (isRecording) {
            mediaRecorder?.apply {
                try {
                    // MediaRecorder.stop() works directly from paused state
                    // No need to resume() first — it avoids a race with
                    // the system tearing down MediaProjection
                    stop()
                    Log.d(TAG, "MediaRecorder stopped successfully")
                } catch (e: Exception) {
                    Log.e(TAG, "Error stopping MediaRecorder: ${e.message}", e)
                }
                reset()
                release()
            }
        } else {
            mediaRecorder?.apply {
                reset()
                release()
            }
        }
        mediaRecorder = null
        isRecording = false
    }

    private fun stopMediaCodecRecording() {
        // 1. Signal threads to stop
        isEncoding = false

        // 2. Signal video encoder end of stream
        try {
            videoEncoder?.signalEndOfInputStream()
        } catch (e: Exception) {
            Log.e(TAG, "Error signaling video EOS: ${e.message}")
        }

        // 3. Wake up any threads waiting on muxer lock
        synchronized(muxerLock) {
            muxerLock.notifyAll()
        }

        // 4. Wait for threads to finish
        try {
            videoDrainThread?.join(3000)
            audioCaptureThread?.join(3000)
        } catch (e: InterruptedException) {
            Log.e(TAG, "Thread join interrupted")
        }
        videoDrainThread = null
        audioCaptureThread = null

        // 5. Release all resources
        cleanupMediaCodecResources()
        isRecording = false
    }

    private fun cleanupMediaCodecResources() {
        try { audioRecord?.release() } catch (e: Exception) { Log.e(TAG, "AudioRecord release: ${e.message}") }
        audioRecord = null

        try { videoEncoder?.stop(); videoEncoder?.release() } catch (e: Exception) { Log.e(TAG, "VideoEncoder release: ${e.message}") }
        videoEncoder = null

        try { audioEncoder?.stop(); audioEncoder?.release() } catch (e: Exception) { Log.e(TAG, "AudioEncoder release: ${e.message}") }
        audioEncoder = null

        try {
            if (muxerStarted) mediaMuxer?.stop()
            mediaMuxer?.release()
        } catch (e: Exception) { Log.e(TAG, "MediaMuxer release: ${e.message}") }
        mediaMuxer = null
        muxerStarted = false
    }

    // ============================
    // Notification
    // ============================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Screen Recording", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Screen recording service"
                enableLights(false)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(message: String): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ViewCast Recording")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, createNotification(message))
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
