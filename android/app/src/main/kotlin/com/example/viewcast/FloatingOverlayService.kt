package com.example.viewcast

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

class FloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var expandedView: View? = null
    private var isExpanded = false
    private var isPaused = false

    // For recording timer pulse animation
    private var pulseAnimator: ValueAnimator? = null

    companion object {
        private const val TAG = "FloatingOverlay"

        // Bubble size (dp → will convert to px)
        private const val BUBBLE_SIZE_DP = 48
        private const val BUTTON_SIZE_DP = 40
        private const val EXPANDED_PADDING_DP = 8

        const val ACTION_SHOW = "SHOW"
        const val ACTION_HIDE = "HIDE"
        const val ACTION_UPDATE_STATE = "UPDATE_STATE"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            when (it.action) {
                ACTION_SHOW -> {
                    isPaused = false
                    showOverlay()
                }
                ACTION_HIDE -> {
                    hideOverlay()
                    stopSelf()
                }
                ACTION_UPDATE_STATE -> {
                    isPaused = it.getBooleanExtra("isPaused", false)
                    updateOverlayState()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        hideOverlay()
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun showOverlay() {
        if (floatingView != null) return // Already showing

        val bubbleSize = dpToPx(BUBBLE_SIZE_DP)

        // Create the floating bubble
        val bubble = FrameLayout(this).apply {
            // Red circle background
            background = createCircleDrawable(Color.parseColor("#E53935"), bubbleSize)
            elevation = dpToPx(6).toFloat()
        }

        // Record icon inside bubble
        val recordIcon = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.WHITE)
            val iconPad = dpToPx(10)
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }
        bubble.addView(recordIcon, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        floatingView = bubble

        // Window layout params
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            bubbleSize,
            bubbleSize,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dpToPx(16)
            y = dpToPx(100)
        }

        // Make it draggable + tappable
        setupTouchListener(bubble, params)

        try {
            windowManager?.addView(bubble, params)
            startPulseAnimation(bubble)
            Log.d(TAG, "Overlay shown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show overlay: ${e.message}", e)
        }
    }

    private fun setupTouchListener(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        val tapThreshold = dpToPx(8)

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()

                    if (Math.abs(dx) > tapThreshold || Math.abs(dy) > tapThreshold) {
                        isDragging = true
                    }

                    if (isDragging) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        try {
                            windowManager?.updateViewLayout(view, params)
                        } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        // It was a tap
                        toggleExpandedControls(params)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleExpandedControls(bubbleParams: WindowManager.LayoutParams) {
        if (isExpanded) {
            hideExpandedControls()
        } else {
            showExpandedControls(bubbleParams)
        }
    }

    private fun showExpandedControls(bubbleParams: WindowManager.LayoutParams) {
        if (expandedView != null) return

        val buttonSize = dpToPx(BUTTON_SIZE_DP)
        val padding = dpToPx(EXPANDED_PADDING_DP)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = createRoundRectDrawable(Color.parseColor("#2C2C2C"), dpToPx(24))
            elevation = dpToPx(8).toFloat()
            setPadding(padding * 2, padding, padding * 2, padding)
            gravity = Gravity.CENTER_VERTICAL
        }

        // Pause/Resume button
        val pauseResumeBtn = ImageView(this).apply {
            setImageResource(
                if (isPaused) android.R.drawable.ic_media_play
                else android.R.drawable.ic_media_pause
            )
            setColorFilter(Color.WHITE)
            val iconPad = dpToPx(6)
            setPadding(iconPad, iconPad, iconPad, iconPad)
            background = createCircleDrawable(
                if (isPaused) Color.parseColor("#1E88E5") else Color.parseColor("#FB8C00"),
                buttonSize
            )
            tag = "pauseResume"
            setOnClickListener {
                if (isPaused) {
                    sendRecordingAction(ScreenRecordService.ACTION_RESUME)
                    isPaused = false
                } else {
                    sendRecordingAction(ScreenRecordService.ACTION_PAUSE)
                    isPaused = true
                }
                updateExpandedButtons()
                updateOverlayState()
            }
        }
        container.addView(pauseResumeBtn, LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
            marginEnd = padding
        })

        // Stop button
        val stopBtn = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_media_pause) // We'll use a square/stop icon
            setColorFilter(Color.WHITE)
            val iconPad = dpToPx(6)
            setPadding(iconPad, iconPad, iconPad, iconPad)
            background = createCircleDrawable(Color.parseColor("#E53935"), buttonSize)
            setOnClickListener {
                // Stop recording
                sendRecordingAction(ScreenRecordService.ACTION_STOP)
                hideExpandedControls()
                // Overlay will be hidden by ScreenRecordService when it stops
            }
        }
        // Use a stop square icon
        stopBtn.setImageResource(android.R.drawable.ic_delete)
        container.addView(stopBtn, LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
            marginEnd = padding
        })

        // Close/minimize button
        val closeBtn = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.parseColor("#AAAAAA"))
            val iconPad = dpToPx(8)
            setPadding(iconPad, iconPad, iconPad, iconPad)
            setOnClickListener {
                hideExpandedControls()
            }
        }
        container.addView(closeBtn, LinearLayout.LayoutParams(buttonSize, buttonSize))

        expandedView = container

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE

        val expandedWidth = (buttonSize * 3) + (padding * 6)
        val expandedParams = WindowManager.LayoutParams(
            expandedWidth,
            buttonSize + (padding * 2),
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = bubbleParams.x
            y = bubbleParams.y + dpToPx(BUBBLE_SIZE_DP) + dpToPx(8)
        }

        try {
            windowManager?.addView(container, expandedParams)
            isExpanded = true
            Log.d(TAG, "Expanded controls shown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show expanded controls: ${e.message}", e)
        }
    }

    private fun hideExpandedControls() {
        expandedView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {}
        }
        expandedView = null
        isExpanded = false
    }

    private fun updateExpandedButtons() {
        val container = expandedView as? LinearLayout ?: return
        val pauseResumeBtn = container.findViewWithTag<ImageView>("pauseResume") ?: return
        val buttonSize = dpToPx(BUTTON_SIZE_DP)

        pauseResumeBtn.setImageResource(
            if (isPaused) android.R.drawable.ic_media_play
            else android.R.drawable.ic_media_pause
        )
        pauseResumeBtn.background = createCircleDrawable(
            if (isPaused) Color.parseColor("#1E88E5") else Color.parseColor("#FB8C00"),
            buttonSize
        )
    }

    private fun updateOverlayState() {
        val bubble = floatingView ?: return
        val bubbleSize = dpToPx(BUBBLE_SIZE_DP)

        if (isPaused) {
            bubble.background = createCircleDrawable(Color.parseColor("#FB8C00"), bubbleSize)
            stopPulseAnimation()
        } else {
            bubble.background = createCircleDrawable(Color.parseColor("#E53935"), bubbleSize)
            startPulseAnimation(bubble)
        }
    }

    private fun startPulseAnimation(view: View) {
        stopPulseAnimation()
        pulseAnimator = ValueAnimator.ofFloat(1f, 0.7f, 1f).apply {
            duration = 1500
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val value = animator.animatedValue as Float
                view.alpha = value
            }
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        floatingView?.alpha = 1f
    }

    private fun sendRecordingAction(action: String) {
        val intent = Intent(this, ScreenRecordService::class.java).apply {
            this.action = action
        }
        try {
            startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send action $action: ${e.message}", e)
        }
    }

    private fun hideOverlay() {
        stopPulseAnimation()
        hideExpandedControls()
        floatingView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {}
        }
        floatingView = null
        Log.d(TAG, "Overlay hidden")
    }

    // ========== Drawing helpers ==========

    private fun createCircleDrawable(color: Int, size: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(size, size)
        }
    }

    private fun createRoundRectDrawable(color: Int, cornerRadius: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            this.cornerRadius = cornerRadius.toFloat()
            setColor(color)
        }
    }
}
