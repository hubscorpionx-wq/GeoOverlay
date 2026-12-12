package com.geooverlay.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Point
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import com.geooverlay.app.R
import com.geooverlay.app.geometry.GeometryEngine
import com.geooverlay.app.ui.MainActivity

/**
 * Servizio in primo piano che possiede le finestre overlay e collega i componenti:
 *
 *   SettingsManager ─▶ BoundaryController ─┐
 *                     TargetController  ───┼─▶ GeometryEngine ─▶ DrawingRenderer ─▶ OverlayCanvasView
 *   HandleWindow (tocco) ──────────────────┘
 *
 * Struttura delle finestre:
 *  - 1 finestra di disegno a schermo intero, NON toccabile (il tocco passa all'app sotto);
 *  - piccole finestre di tocco solo su: target principale, target secondario, 4 angoli, maniglia di spostamento;
 *  - la barra di controllo.
 */
class OverlayService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var wm: WindowManager
    private lateinit var settings: SettingsManager
    private lateinit var boundary: BoundaryController
    private lateinit var targets: TargetController
    private lateinit var renderer: DrawingRenderer
    private lateinit var canvasView: OverlayCanvasView
    private lateinit var controlBar: ControlBar

    private lateinit var mainHandle: HandleWindow
    private lateinit var secondaryHandle: HandleWindow
    private lateinit var moveHandle: HandleWindow
    private val cornerHandles = LinkedHashMap<Corner, HandleWindow>()

    private var controlsVisible = true
    private var density = 1f
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!started) {
            if (!Settings.canDrawOverlays(this)) {
                stopSelf()
                return START_NOT_STICKY
            }
            setupOverlay()
            started = true
            isRunning = true
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------- setup

    private fun setupOverlay() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        density = resources.displayMetrics.density
        settings = SettingsManager(this)
        val screen = screenSize()
        boundary = BoundaryController(settings, screen.x, screen.y, minSizePx = 80.0 * density)
        targets = TargetController(settings, boundary, cornerSnapPx = 6.0 * density)
        renderer = DrawingRenderer(density)

        canvasView = OverlayCanvasView(this, renderer)
        wm.addView(canvasView, OverlayWindows.drawingParams())

        val cornerSize = (44 * density).toInt()
        for (c in Corner.values()) {
            cornerHandles[c] = HandleWindow(this, wm, cornerSize, object : HandleWindow.Listener {
                override fun onDragStart() = boundary.beginDrag()
                override fun onDrag(totalDx: Double, totalDy: Double) {
                    boundary.resizeFromCorner(c, totalDx, totalDy); refresh()
                }
                override fun onDragEnd() = boundary.save()
            }).also { it.attach() }
        }

        moveHandle = HandleWindow(this, wm, (48 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() = boundary.beginDrag()
            override fun onDrag(totalDx: Double, totalDy: Double) {
                boundary.moveBy(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() = boundary.save()
        }).also { it.attach() }

        // Il secondario viene aggiunto prima del principale: se si sovrappongono, il principale ha la precedenza.
        secondaryHandle = HandleWindow(this, wm, (48 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() = targets.beginSecondaryDrag()
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragSecondary(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() = targets.save()
        }).also { it.attach() }

        mainHandle = HandleWindow(this, wm, (56 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() = targets.beginMainDrag()
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragMain(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() = targets.save()
        }).also { it.attach() }

        controlBar = ControlBar(this, wm, density, object : ControlBar.Actions {
            override fun onToggleControls() = setControlsVisible(!controlsVisible)
            override fun onStepSecondary(pixels: Double) {
                targets.stepSecondary(pixels); refresh()
            }
            override fun onStepEnd() = targets.save()
            override fun onOpenSettings() {
                startActivity(Intent(this@OverlayService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            override fun onClose() = stopSelf()
        }).also { it.attach() }

        settings.register(this)
        refresh()
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        cornerHandles.values.forEach { it.setVisible(visible) }
        moveHandle.setVisible(visible)
        mainHandle.setVisible(visible)
        secondaryHandle.setVisible(visible)
        controlBar.setControlsVisible(visible)
        refresh()
    }

    // ---------------------------------------------------------------- aggiornamento in tempo reale

    /** Ricalcola la geometria e riposiziona tutte le zone di tocco. Chiamato a ogni movimento. */
    private fun refresh() {
        val b = boundary.bounds
        val main = targets.mainPoint()
        val result = GeometryEngine.compute(b, main, targets.perimeterT, settings.bounces)

        val handleOffset = 20.0 * density
        val movePoint = boundary.moveHandlePoint(handleOffset)
        canvasView.update(
            result,
            DrawingRenderer.Style(
                lineAlpha = settings.lineAlpha,
                lineWidthDp = settings.lineWidthDp,
                showPocketLines = settings.showPocketLines,
                showReflection = settings.showReflection,
                showBouncePoints = settings.showBouncePoints,
                showCoordinates = settings.showCoordinates,
                controlsVisible = controlsVisible,
            ),
            movePoint,
        )

        mainHandle.moveCenterTo(result.mainPoint.x, result.mainPoint.y)
        secondaryHandle.moveCenterTo(result.secondaryPoint.x, result.secondaryPoint.y)
        moveHandle.moveCenterTo(movePoint.x, movePoint.y)
        for ((c, h) in cornerHandles) {
            val p = boundary.cornerPoint(c)
            h.moveCenterTo(p.x, p.y)
        }
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (!started || key == null) return
        if (key in SettingsManager.LAYOUT_KEYS) return // scritte dal servizio stesso durante il trascinamento
        when (key) {
            SettingsManager.K_ASPECT -> boundary.applyAspectRatio(save = true)
            SettingsManager.K_RESET -> {
                boundary.load()
                boundary.save()
                targets.reload()
            }
        }
        refresh()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!started) return
        val s = screenSize()
        boundary.onScreenSizeChanged(s.x, s.y)
        refresh()
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        val w = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val r = w.currentWindowMetrics.bounds
            Point(r.width(), r.height())
        } else {
            Point().also { w.defaultDisplay.getRealSize(it) }
        }
    }

    // ---------------------------------------------------------------- notifica / ciclo di vita

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    override fun onDestroy() {
        if (started) {
            settings.unregister(this)
            boundary.save()
            targets.save()
            controlBar.detach()
            mainHandle.detach()
            secondaryHandle.detach()
            moveHandle.detach()
            cornerHandles.values.forEach { it.detach() }
            runCatching { wm.removeViewImmediate(canvasView) }
        }
        started = false
        isRunning = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.geooverlay.app.STOP"
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 1

        @Volatile
        var isRunning = false
            private set

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
