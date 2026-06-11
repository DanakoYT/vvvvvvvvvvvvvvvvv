package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.text.DecimalFormat

class FpsOverlayService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null
    private var logoImageView: ImageView? = null
    private lateinit var prefsManager: PrefsManager
    private val handler = Handler(Looper.getMainLooper())

    // Telemetry values
    private var currentFps = 60
    private var currentRamPercentage = 0
    private var currentTemp = 0.0f

    // Views holding live elements
    private var statsContainer: LinearLayout? = null
    private var menuContainer: LinearLayout? = null

    private var fpsTextView: TextView? = null
    private var ramTextView: TextView? = null
    private var tempTextView: TextView? = null
    private var dividerFpsRam: View? = null
    private var dividerRamTemp: View? = null

    // State indicators
    private var isMenuExpanded = false
    private var isMinimizedMode = false
    private var frameCount = 0
    private var fpsCalculationStartNanos = 0L
    private var isServiceRunning = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isServiceRunning) return

            if (fpsCalculationStartNanos == 0L) {
                fpsCalculationStartNanos = frameTimeNanos
            } else {
                frameCount++
                val elapsedNanos = frameTimeNanos - fpsCalculationStartNanos
                val intervalNanos = getIntervalNanos()
                
                if (elapsedNanos >= intervalNanos) {
                    val calculatedFps = (frameCount * 1_000_000_000L).toDouble() / elapsedNanos
                    currentFps = calculatedFps.toInt().coerceIn(1, 240) // clamp values
                    
                    updateFpsDisplay()
                    
                    frameCount = 0
                    fpsCalculationStartNanos = frameTimeNanos
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // Periodic tasks for RAM and Temp
    private val telemetryRunnable = object : Runnable {
        override fun run() {
            if (!isServiceRunning) return
            
            updateRamUsage()
            updateBatteryTemperature()
            
            val intervalMs = when (prefsManager.updateRate) {
                "FAST" -> 250L
                "MEDIUM" -> 500L
                "SLOW" -> 1000L
                else -> 500L
            }
            handler.postDelayed(this, intervalMs)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        prefsManager = PrefsManager(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        
        // Listen to preference changes
        getSharedPreferences("gaming_fps_prefs", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(this)

        startForegroundServiceNotification()
        createOverlayWindow()
        
        // Start FPS tracking
        Choreographer.getInstance().postFrameCallback(frameCallback)
        
        // Start RAM and Temp tracking
        handler.post(telemetryRunnable)
    }

    private fun getIntervalNanos(): Long {
        return when (prefsManager.updateRate) {
            "FAST" -> 250_000_000L   // 250ms
            "MEDIUM" -> 500_000_000L  // 500ms
            "SLOW" -> 1000_000_000L  // 1000ms
            else -> 500_000_000L
        }
    }

    private fun startForegroundServiceNotification() {
        val channelId = "fps_counter_service_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "FPS Counter Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Runs the ultra-lightweight FPS Overlay monitor with Quick Menu."
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("FPS overlay Active")
            .setContentText("FPS, RAM, & Temp monitor overlay with Quick Menu is running.")
            .setSmallIcon(android.R.drawable.ic_menu_compass) 
            .setContentIntent(pendingIntent)
            .build()

        startForeground(1337, notification)
    }

    private fun createOverlayWindow() {
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView)
            } catch (e: Exception) {
                // Ignore if not added
            }
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 150
        }

        val context = this
        // Main container
        overlayView = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            
            // Set padding
            val pX = sizeMetrics.paddingX
            val pY = sizeMetrics.paddingY
            setPadding(pX, pY, pX, pY)

            // Setup dynamic theme styling
            updateOverlayStyle(this)
        }

        // Stats Container
        statsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Initialize branding logo image representing the lightning speedometer selected by user
        val density = resources.displayMetrics.density
        val iconSizePx = (sizeMetrics.textSizeSp * 1.35f * density).toInt()

        logoImageView = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
                setMargins(0, 0, sizeMetrics.margin, 0)
            }
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        // Initialize display sub-elements
        fpsTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "--- FPS"
            visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
        }

        dividerFpsRam = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth, sizeMetrics.dividerHeight).apply {
                setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
            }
            setBackgroundColor(Color.argb(80, 255, 255, 255))
            visibility = if (prefsManager.showFps && prefsManager.showRam && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        ramTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "RAM: --%"
            visibility = if (prefsManager.showRam && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        dividerRamTemp = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth, sizeMetrics.dividerHeight).apply {
                setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
            }
            setBackgroundColor(Color.argb(80, 255, 255, 255))
            visibility = if ((prefsManager.showFps || prefsManager.showRam) && prefsManager.showTemp && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        tempTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "--.-°C"
            visibility = if (prefsManager.showTemp && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        // Add to stats layout container
        statsContainer?.apply {
            logoImageView?.let { addView(it) }
            addView(fpsTextView)
            addView(dividerFpsRam)
            addView(ramTextView)
            addView(dividerRamTemp)
            addView(tempTextView)
        }

        // Slide-out Menu Container
        menuContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE // Hidden initially, pops up on widget click
            
            // Separator line between stats and buttons
            val sep = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth * 2, sizeMetrics.dividerHeight).apply {
                    setMargins(sizeMetrics.margin * 2, 0, sizeMetrics.margin * 2, 0)
                }
                setBackgroundColor(Color.argb(120, 255, 255, 255))
            }
            addView(sep)

            // Button 1: Boost RAM
            val btnBoost = createMiniMenuButton("🧹") {
                System.gc()
                Runtime.getRuntime().gc()
                Toast.makeText(context, "🧹 Бустер: ОЗУ со свистом очищена!", Toast.LENGTH_SHORT).show()
                // Auto collapse menu after action
                toggleMiniMenu()
            }
            addView(btnBoost)

            // Button 2: Minimize Toggle (Turns telemetry on/off, keeps ONLY raw fps)
            val btnMin = createMiniMenuButton(if (isMinimizedMode) "🔍" else "💎") {
                isMinimizedMode = !isMinimizedMode
                Toast.makeText(context, if (isMinimizedMode) "Мини-режим (Только FPS)" else "Полный режим", Toast.LENGTH_SHORT).show()
                applyMinimizedToggle()
                toggleMiniMenu()
            }
            addView(btnMin)

            // Button 3: Main Dashboard Back
            val btnApp = createMiniMenuButton("⚙️") {
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(launchIntent)
                toggleMiniMenu()
            }
            addView(btnApp)

            // Button 4: Shutdown
            val btnStop = createMiniMenuButton("❌") {
                prefsManager.isRunning = false
                stopSelf()
            }
            addView(btnStop)
        }

        // Add everything to main layout container
        overlayView?.apply {
            statsContainer?.let { addView(it) }
            menuContainer?.let { addView(it) }
        }

        // Setup flawless dragging movement + click dispatcher
        setupDragTouchListener(params)

        try {
            windowManager.addView(overlayView, params)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun createMiniMenuButton(emoji: String, onClick: () -> Unit): TextView {
        val density = resources.displayMetrics.density
        val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
        
        return TextView(this).apply {
            text = emoji
            textSize = sizeMetrics.textSizeSp + 1f
            gravity = Gravity.CENTER
            setPadding((6 * density).toInt(), (3 * density).toInt(), (6 * density).toInt(), (3 * density).toInt())
            
            val themeColor = getThemeColorHex()
            val strokeWidth = (1 * density).toInt()
            
            // High-tech borders for micro menu buttons
            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6 * density
                setColor(Color.argb(60, 255, 255, 255))
                setStroke(strokeWidth, themeColor)
            }
            background = shape

            // Nice touch margins
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = (5 * density).toInt()
                rightMargin = (5 * density).toInt()
            }

            setOnClickListener {
                onClick()
            }
        }
    }

    private fun toggleMiniMenu() {
        isMenuExpanded = !isMenuExpanded
        handler.post {
            menuContainer?.visibility = if (isMenuExpanded) View.VISIBLE else View.GONE
            // Highlight container border when menu is open
            overlayView?.let { updateOverlayStyle(it) }
        }
    }

    private fun applyMinimizedToggle() {
        handler.post {
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            ramTextView?.visibility = if (showRam) View.VISIBLE else View.GONE
            tempTextView?.visibility = if (showTemp) View.VISIBLE else View.GONE

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamTemp?.visibility = if ((prefsManager.showFps || showRam) && showTemp) View.VISIBLE else View.GONE

            // Re-render menu toggle button state next time it is displayed
            val btnMin = menuContainer?.getChildAt(2) as? TextView
            btnMin?.text = if (isMinimizedMode) "🔍" else "💎"

            overlayView?.let { updateOverlayStyle(it) }
        }
    }

    private fun setupDragTouchListener(params: WindowManager.LayoutParams) {
        overlayView?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var startTime = 0L

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                // Allows buttons in overlay to receive standard clicks properly
                if (isMenuExpanded && event.x > (statsContainer?.width ?: 0)) {
                    // Let the default touch system handle child clicks if inside menu area
                    v.onTouchEvent(event)
                }

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        startTime = System.currentTimeMillis()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaX = event.rawX - initialTouchX
                        val deltaY = event.rawY - initialTouchY
                        params.x = initialX + deltaX.toInt()
                        params.y = initialY + deltaY.toInt()
                        try {
                            windowManager.updateViewLayout(overlayView, params)
                        } catch (e: Exception) {
                            // Suppress errors during rotation or system interruptions
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val deltaX = event.rawX - initialTouchX
                        val deltaY = event.rawY - initialTouchY
                        val duration = System.currentTimeMillis() - startTime
                        
                        // Treat as tap click if we barely moved and lifted in under 300ms
                        if (Math.abs(deltaX) < 15 && Math.abs(deltaY) < 15 && duration < 300) {
                            // Check if click was inside stats area (prevent eating button hits)
                            if (event.x < (statsContainer?.width ?: 0)) {
                                toggleMiniMenu()
                            } else if (!isMenuExpanded) {
                                toggleMiniMenu()
                            }
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun getThemeColorHex(): Int {
        return when (prefsManager.overlayColor) {
            "CYAN" -> 0xFF22D3EE.toInt()
            "VIOLET" -> 0xFFD0BCFF.toInt()
            "GREEN" -> 0xFF34D399.toInt()
            "RED" -> 0xFFF87171.toInt()
            "ORANGE" -> 0xFFFB923C.toInt()
            else -> 0xFF22D3EE.toInt()
        }
    }

    private fun updateOverlayStyle(layout: LinearLayout) {
        val colorHex = getThemeColorHex()
        val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
        val alphaVal = (prefsManager.transparency * 255).toInt().coerceIn(0, 255)
        
        // Dark premium gaming background (solid black or high opacity dark blue)
        val backgroundColor = Color.argb(alphaVal, 10, 10, 15)

        // Highlight border neon green or cyan when menu is expanded as interactive status indicator
        val strokeColor = if (isMenuExpanded) {
            0xFFFFD700.toInt() // Gold glow while configuring
        } else {
            colorHex
        }
        
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = sizeMetrics.radiusPx
            setColor(backgroundColor)
            setStroke(sizeMetrics.strokeWidth, strokeColor)
        }
        layout.background = shape
    }

    // Dynamic metrics helper
    private fun updateFpsDisplay() {
        val fps = currentFps
        val colorHex = getThemeColorHex()

        handler.post {
            fpsTextView?.apply {
                text = "$fps FPS"
                if (fps < 30) {
                    setTextColor(Color.parseColor("#EF4444")) // Emergency red
                } else if (fps < 50) {
                    setTextColor(Color.parseColor("#F59E0B")) // Thermal drop alert
                } else {
                    setTextColor(colorHex)
                }
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamTemp?.visibility = if ((prefsManager.showFps || showRam) && showTemp) View.VISIBLE else View.GONE
        }
    }

    private fun updateRamUsage() {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        
        val total = memoryInfo.totalMem.toDouble()
        val available = memoryInfo.availMem.toDouble()
        val percent = (((total - available) / total) * 100).toInt().coerceIn(0, 100)
        
        currentRamPercentage = percent

        handler.post {
            ramTextView?.apply {
                text = "RAM: $percent%"
                if (percent > 85) {
                    setTextColor(Color.parseColor("#EF4444")) 
                } else {
                    setTextColor(Color.WHITE)
                }
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamTemp?.visibility = if ((prefsManager.showFps || showRam) && showTemp) View.VISIBLE else View.GONE
        }
    }

    private fun updateBatteryTemperature() {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val batteryStatus = registerReceiver(null, filter)
        val tempVal = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.toFloat() ?: 0f
        val tempCelsius = tempVal / 10f
        
        currentTemp = tempCelsius

        val df = DecimalFormat("#.#")
        val formattedTemp = df.format(tempCelsius)

        handler.post {
            tempTextView?.apply {
                text = "$formattedTemp°C"
                if (tempCelsius > 42.0f) {
                    setTextColor(Color.parseColor("#EF4444")) 
                } else if (tempCelsius > 38.0f) {
                    setTextColor(Color.parseColor("#FB923C")) 
                } else {
                    setTextColor(Color.parseColor("#38BDF8")) 
                }
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerRamTemp?.visibility = if ((prefsManager.showFps || showRam) && showTemp) View.VISIBLE else View.GONE
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        handler.post {
            val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            val density = resources.displayMetrics.density
            val iconSizePx = (sizeMetrics.textSizeSp * 1.35f * density).toInt()
            
            logoImageView?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = iconSizePx
                    height = iconSizePx
                    setMargins(0, 0, sizeMetrics.margin, 0)
                }
            }

            fpsTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
            }
            
            ramTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (showRam) View.VISIBLE else View.GONE
            }
            
            tempTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (showTemp) View.VISIBLE else View.GONE
            }

            dividerFpsRam?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = sizeMetrics.dividerWidth
                    height = sizeMetrics.dividerHeight
                    setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
                }
                visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            }

            dividerRamTemp?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = sizeMetrics.dividerWidth
                    height = sizeMetrics.dividerHeight
                    setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
                }
                visibility = if ((prefsManager.showFps || showRam) && showTemp) View.VISIBLE else View.GONE
            }

            // Sync menu buttons sizes too
            menuContainer?.let {
                for (i in 1 until it.childCount) {
                    val btn = it.getChildAt(i) as? TextView
                    btn?.textSize = sizeMetrics.textSizeSp + 1f
                }
            }

            overlayView?.apply {
                val pX = sizeMetrics.paddingX
                val pY = sizeMetrics.paddingY
                setPadding(pX, pY, pX, pY)
                updateOverlayStyle(this)
            }
        }
    }

    class SizeMetrics(
        val paddingX: Int,
        val paddingY: Int,
        val margin: Int,
        val textSizeSp: Float,
        val dividerWidth: Int,
        val dividerHeight: Int,
        val radiusPx: Float,
        val strokeWidth: Int
    )

    private fun getDimensionsForSize(size: String): SizeMetrics {
        val density = resources.displayMetrics.density
        return when (size) {
            "SMALL" -> SizeMetrics(
                paddingX = (8 * density).toInt(),
                paddingY = (5 * density).toInt(),
                margin = (6 * density).toInt(),
                textSizeSp = 12f,
                dividerWidth = (1 * density).toInt(),
                dividerHeight = (12 * density).toInt(),
                radiusPx = 8 * density,
                strokeWidth = (1.5 * density).toInt()
            )
            "LARGE" -> SizeMetrics(
                paddingX = (18 * density).toInt(),
                paddingY = (11 * density).toInt(),
                margin = (12 * density).toInt(),
                textSizeSp = 17f,
                dividerWidth = (2 * density).toInt(),
                dividerHeight = (18 * density).toInt(),
                radiusPx = 16 * density,
                strokeWidth = (2.5 * density).toInt()
            )
            else -> SizeMetrics( // MEDIUM
                paddingX = (13 * density).toInt(),
                paddingY = (8 * density).toInt(),
                margin = (9 * density).toInt(),
                textSizeSp = 14f,
                dividerWidth = (1.5 * density).toInt(),
                dividerHeight = (15 * density).toInt(),
                radiusPx = 12 * density,
                strokeWidth = (2 * density).toInt()
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        getSharedPreferences("gaming_fps_prefs", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(this)
        
        handler.removeCallbacksAndMessages(null)
        
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView)
            } catch (e: Exception) {
                // Ignore if not present
            }
        }
    }
}
