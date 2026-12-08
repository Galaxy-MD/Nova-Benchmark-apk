package com.novamark.omega

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class OverlayTelemetryService : Service() {

    private var windowManager: WindowManager? = null
    private var rootContainer: View? = null
    private var statsTextView: TextView? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updateJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        startForegroundNotification()
        createCompactOverlayView()
        startTelemetryLoop()
    }

    private fun startForegroundNotification() {
        val channelId = "novamark_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                channelId,
                "NovaMark Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("NovaMark Omega")
                .setContentText("Superposition compacte active")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("NovaMark Omega")
                .setContentText("Superposition compacte active")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .build()
        }

        startForeground(1042, notification)
    }

    private fun createCompactOverlayView() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val background = GradientDrawable().apply {
            setColor(Color.parseColor("#E60D111A"))
            cornerRadius = 18f
            setStroke(2, Color.parseColor("#38BDF8"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 8, 12, 8)
            setBackgroundDrawable(background)
        }

        val tvStats = TextView(this).apply {
            text = "RAM --% • CPU --%\n-- MHz • T° -- • --"
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setLineSpacing(2f, 1.0f)
        }

        val tvClose = TextView(this).apply {
            text = " ×"
            setTextColor(Color.parseColor("#F87171"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(12, 0, 2, 0)
            setOnClickListener {
                stopSelf()
            }
        }

        container.addView(tvStats)
        container.addView(tvClose)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 96
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        tvStats.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = initialX + (event.rawX - touchX).toInt()
                    layoutParams.y = initialY + (event.rawY - touchY).toInt()
                    windowManager?.updateViewLayout(rootContainer ?: v, layoutParams)
                    true
                }
                else -> false
            }
        }

        rootContainer = container
        statsTextView = tvStats
        windowManager?.addView(container, layoutParams)
    }

    private fun startTelemetryLoop() {
        updateJob?.cancel()
        updateJob = serviceScope.launch {
            while (isActive) {
                val snap = ResourceMonitor.readSnapshot(this@OverlayTelemetryService)
                val tempStr = if (snap.cpuTempC > 0f) "${"%.1f".format(snap.cpuTempC)}°C" else "N/D"
                val netShort = when (snap.networkType) {
                    "Wi-Fi" -> "WiFi"
                    "Données mobiles" -> "4G/5G"
                    else -> snap.networkType
                }
                statsTextView?.text =
                    "RAM ${snap.ramPercent.toInt()}% (${snap.usedRamMb}/${snap.totalRamMb}M) • CPU ${"%.1f".format(snap.cpuPercent)}%\n" +
                    "${snap.cpuFreqMhz.toInt()}MHz • Processeur T° $tempStr • BAT ${snap.batteryPercent}% • $netShort"
                delay(1000L)
            }
        }
    }

    override fun onDestroy() {
        updateJob?.cancel()
        serviceScope.cancel()
        rootContainer?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        rootContainer = null
        statsTextView = null
        super.onDestroy()
    }
}
