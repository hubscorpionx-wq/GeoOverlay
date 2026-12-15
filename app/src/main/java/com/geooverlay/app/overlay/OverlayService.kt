package com.geooverlay.app.overlay

import android.app.Activity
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
import android.graphics.Color
import android.graphics.Point
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import com.geooverlay.app.R
import com.geooverlay.app.geometry.GeometryEngine
import com.geooverlay.app.geometry.ShotAnalysis
import com.geooverlay.app.vision.BallClassification
import com.geooverlay.app.vision.BallKind
import com.geooverlay.app.vision.ObservedBall
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import com.geooverlay.app.geometry.Side
import com.geooverlay.app.geometry.Vec2
import com.geooverlay.app.ui.MainActivity
import com.geooverlay.app.vision.BallDetector
import com.geooverlay.app.vision.TableDetector
import com.geooverlay.app.geometry.Bounds
import android.graphics.Bitmap
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    private val edgeHandles = LinkedHashMap<Edge, HandleWindow>()
    private lateinit var mainGrip: HandleWindow
    private lateinit var secondaryGrip: HandleWindow
    private var screenW = 0
    private var screenH = 0

    private var controlsVisible = true
    private lateinit var magnifier: Magnifier
    private lateinit var quickMenu: QuickMenu
    /** Target che la lente sta ingrandendo: 0 nessuno, 1 principale, 2 sul bordo. */
    private var magnifierTarget = 0
    /** Target trascinato in questo momento (anche con la lente spenta): 0, 1 principale, 2 sul bordo. */
    private var dragTarget = 0
    /** Barra di controllo espansa o ridotta (ridurla non nasconde maniglie né target). */
    private var barExpanded = true
    private var resizeMode = false
    private var resizeSnapshot: com.geooverlay.app.geometry.Bounds? = null
    private var density = 1f
    private var started = false
    private var capturePending = false
    private var captureGeneration = 0
    private val analysisWorker = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var scanBalls: List<ObservedBall> = emptyList()
    private var scanBounds: Bounds? = null
    private var analysisGeneration = 0
    private val expireAnalysis = Runnable { clearAnalysis() }


    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            val projCode = intent?.getIntExtra(EXTRA_PROJ_CODE, 0) ?: 0
            @Suppress("DEPRECATION")
            val projData: Intent? = intent?.getParcelableExtra(EXTRA_PROJ_DATA)
            val withProjection = projData != null && projCode == Activity.RESULT_OK
            try {
                startInForeground(withProjection)
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                setupOverlay()
                if (withProjection) magnifier.startCapture(projCode, projData!!, screenW, screenH)
                started = true
                isRunning = true
            } catch (e: Exception) {
                android.util.Log.e("GeoOverlay", "Avvio overlay fallito", e)
                Toast.makeText(this, "Impossibile avviare l'overlay. Controlla i permessi.", Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- setup

    private fun setupOverlay() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        density = resources.displayMetrics.density
        settings = SettingsManager(this)
        val screen = screenSize()
        screenW = screen.x
        screenH = screen.y
        boundary = BoundaryController(settings, screen.x, screen.y, minSizePx = 80.0 * density)
        targets = TargetController(settings, boundary, cornerSnapPx = 6.0 * density)
        renderer = DrawingRenderer(density)

        canvasView = OverlayCanvasView(this, renderer)
        magnifier = Magnifier(this, wm, density)
        quickMenu = QuickMenu(this, wm, density, settings, ::scanTable, ::clearAnalysis)
        wm.addView(canvasView, OverlayWindows.drawingParams())

        val cornerSize = (44 * density).toInt()
        for (c in Corner.values()) {
            cornerHandles[c] = HandleWindow(this, wm, cornerSize, object : HandleWindow.Listener {
                override fun onDragStart() = boundary.beginDrag()
                override fun onDrag(totalDx: Double, totalDy: Double) {
                    boundary.resizeFromCorner(c, totalDx, totalDy); refresh()
                }
                override fun onDragEnd() {}
            })
            cornerHandles.getValue(c).attach()
        }

        for (e in Edge.values()) {
            edgeHandles[e] = HandleWindow(this, wm, (40 * density).toInt(), object : HandleWindow.Listener {
                override fun onDragStart() {
                    // Un lato alla volta: le proporzioni bloccate non avrebbero senso, quindi diventano libere.
                    if (settings.aspectRatio > 0f) settings.aspectRatio = 0f
                    boundary.beginDrag()
                }
                override fun onDrag(totalDx: Double, totalDy: Double) {
                    boundary.resizeFromEdge(e, totalDx, totalDy); refresh()
                }
                override fun onDragEnd() {}
            })
            edgeHandles.getValue(e).attach()
        }

        moveHandle = HandleWindow(this, wm, (48 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() = boundary.beginDrag()
            override fun onDrag(totalDx: Double, totalDy: Double) {
                boundary.moveBy(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() {}
        })
        moveHandle.attach()

        // Maniglie sfalsate: si trascina da qui e il dito non copre il target.
        secondaryGrip = HandleWindow(this, wm, (52 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() {
                targets.beginSecondaryDrag(); startMagnifier(2)
            }
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragSecondary(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() {
                targets.save(); stopMagnifier()
            }
        })
        secondaryGrip.attach()

        mainGrip = HandleWindow(this, wm, (56 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() {
                targets.beginMainDrag(); startMagnifier(1)
            }
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragMain(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() {
                targets.save(); stopMagnifier()
            }
        })
        mainGrip.attach()

        // Il secondario viene aggiunto prima del principale: se si sovrappongono, il principale ha la precedenza.
        secondaryHandle = HandleWindow(this, wm, (48 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() {
                targets.beginSecondaryDrag(); startMagnifier(2)
            }
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragSecondary(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() {
                targets.save(); stopMagnifier()
            }
        })
        secondaryHandle.attach()

        mainHandle = HandleWindow(this, wm, (56 * density).toInt(), object : HandleWindow.Listener {
            override fun onDragStart() {
                targets.beginMainDrag(); startMagnifier(1)
            }
            override fun onDrag(totalDx: Double, totalDy: Double) {
                targets.dragMain(totalDx, totalDy); refresh()
            }
            override fun onDragEnd() {
                targets.save(); stopMagnifier()
            }
        })
        mainHandle.attach()

        controlBar = ControlBar(this, wm, density, object : ControlBar.Actions {
            override fun onToggleControls() {
                barExpanded = !barExpanded
                controlBar.setControlsVisible(barExpanded)
                if (!barExpanded) quickMenu.hide()
            }
            override fun onAutoSize() = autoSizeArea()
            override fun onQuickMenu() {
                val a = controlBar.menuAnchor()
                quickMenu.toggle(a[0], a[1])
            }
            override fun onResizeToggle() = setResizeMode(!resizeMode, save = true)
            override fun onResizeCancel() = setResizeMode(false, save = false)
            override fun onStepSecondary(pixels: Double) {
                if (scanBounds != null) clearAnalysis()
                targets.stepSecondary(pixels); refresh()
            }
            override fun onStepEnd() = targets.save()
            override fun onOpenSettings() {
                startActivity(Intent(this@OverlayService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            override fun onClose() = stopSelf()
        })
        controlBar.attach()

        settings.register(this)
        applyHandleVisibility()
        refresh()
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        applyHandleVisibility()
        controlBar.setControlsVisible(visible)
        refresh()
    }

    /**
     * Modalità resize: solo qui l'area si sposta e si ridimensiona.
     * Uscendo con save = true la nuova area viene salvata, altrimenti si torna a quella di prima.
     */
    private fun setResizeMode(on: Boolean, save: Boolean) {
        if (on == resizeMode) return
        if (on) {
            clearAnalysis()
            resizeSnapshot = boundary.bounds
        } else {
            if (save) {
                boundary.save()
                val o = if (boundary.landscape) "orizzontale" else "verticale"
                Toast.makeText(this, "Area salvata ($o)", Toast.LENGTH_SHORT).show()
            } else {
                resizeSnapshot?.let { boundary.restore(it) }
            }
            resizeSnapshot = null
        }
        resizeMode = on
        applyHandleVisibility()
        controlBar.setResizeMode(on)
        refresh()
    }

    private fun startMagnifier(which: Int) {
        clearAnalysis()
        dragTarget = which
        // La lente è stata tolta: la cattura dello schermo resta solo per l'aggancio e l'area automatica.
    }

    private fun stopMagnifier() {
        val which = dragTarget
        dragTarget = 0
        magnifierTarget = 0
        magnifier.hide()
        if (which == 1 && settings.autoSnap) snapMainToBall()
    }

    /** Aggancio automatico: nasconde l'overlay un istante, cattura lo schermo e centra il target sulla biglia. */
    private fun snapMainToBall() {
        if (!magnifier.isCapturing || capturePending) return
        capturePending = true
        val generation = ++captureGeneration
        val start = targets.mainPoint()
        canvasView.visibility = View.INVISIBLE
        magnifier.grab { bmp ->
            if (!started || generation != captureGeneration) return@grab
            capturePending = false
            canvasView.visibility = View.VISIBLE
            if (targets.mainPoint().distanceTo(start) > 0.5) return@grab
            val center = bmp?.let { runCatching { findBall(it, start) }.getOrNull() }
            if (center != null) {
                targets.setMainPoint(center)
                targets.save()
            }
            refresh()
        }
    }

    /** Adatta l'area al piano del tavolo riconosciuto sullo schermo. */
    private fun autoSizeArea() {
        clearAnalysis()
        if (!magnifier.isCapturing) {
            Toast.makeText(this, "Per l'area automatica serve il permesso di registrazione schermo: riavvia l'overlay", Toast.LENGTH_LONG).show()
            return
        }
        if (capturePending) return
        capturePending = true
        val generation = ++captureGeneration
        canvasView.visibility = View.INVISIBLE
        magnifier.grab { bmp ->
            if (!started || generation != captureGeneration) return@grab
            capturePending = false
            canvasView.visibility = View.VISIBLE
            val box = bmp?.let { frame ->
                runCatching {
                    val w = min(frame.width, screenW)
                    val h = min(frame.height, screenH)
                    val px = IntArray(w * h)
                    frame.getPixels(px, 0, w, 0, 0, w, h)
                    val c = boundary.bounds.center
                    TableDetector.detect(px, w, h, c.x.toInt(), c.y.toInt())
                }.getOrNull()
            }
            if (box == null) {
                Toast.makeText(this, "Tavolo non riconosciuto: sistema l'area a mano con ⤢", Toast.LENGTH_LONG).show()
            } else {
                // Il tavolo riconosciuto ha già le sue proporzioni esatte.
                if (settings.aspectRatio > 0f) settings.aspectRatio = 0f
                boundary.setBounds(Bounds(box.left.toDouble(), box.top.toDouble(), box.right.toDouble(), box.bottom.toDouble()))
                if (!resizeMode) boundary.save()
                val msg = if (resizeMode) "Area adattata al tavolo: tocca ✓ Salva per tenerla" else "Area adattata al tavolo e salvata"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            refresh()
        }
    }

    /** Cerca una biglia isolata vicino a p nell'immagine dello schermo; null se non ce n'è una affidabile. */
    private fun findBall(bmp: Bitmap, p: Vec2): Vec2? {
        val b = boundary.bounds
        val left = max(0, b.left.toInt())
        val top = max(0, b.top.toInt())
        val right = min(bmp.width, b.right.toInt())
        val bottom = min(bmp.height, b.bottom.toInt())
        if (right - left < 10 || bottom - top < 10) return null

        // Colore del panno campionato su tutta l'area di gioco.
        val step = max(3, min(right - left, bottom - top) / 50)
        val samples = IntArray(((right - left) / step + 1) * ((bottom - top) / step + 1))
        var n = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                samples[n++] = bmp.getPixel(x, y)
                x += step
            }
            y += step
        }
        val felt = BallDetector.estimateFelt(samples, n) ?: return null

        // Finestra di ricerca attorno al target.
        // Zona ampia: il target va sulla biglia più vicina, non serve portarlo proprio sopra.
        val searchR = 90.0 * density
        val half = (searchR + 30.0 * density).toInt()
        val x0 = max(0, p.x.toInt() - half)
        val y0 = max(0, p.y.toInt() - half)
        val x1 = min(bmp.width, p.x.toInt() + half + 1)
        val y1 = min(bmp.height, p.y.toInt() + half + 1)
        val w = x1 - x0
        val h = y1 - y0
        if (w < 8 || h < 8) return null
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, x0, y0, w, h)
        val ball = BallDetector.detect(
            px, w, h, p.x - x0 - 0.5, p.y - y0 - 0.5, searchR, felt,
            b.left - x0, b.top - y0, b.right - x0, b.bottom - y0,
            openRadius = max(2, (min(b.width, b.height) / 30.0 * 0.33).roundToInt()),
        ) ?: return null
        if (!ball.isReliable) return null
        return Vec2(ball.x + x0 + 0.5, ball.y + y0 + 0.5)
    }

    private fun clearAnalysis() {
        analysisGeneration++
        uiHandler.removeCallbacks(expireAnalysis)
        scanBalls = emptyList()
        scanBounds = null
        if (started) refresh()
    }

    /** Scansione su richiesta; nessun tocco viene inviato all'app sottostante. */
    private fun scanTable() {
        if (capturePending || resizeMode) return
        if (!magnifier.isCapturing) {
            Toast.makeText(this, "Serve il permesso di cattura dello schermo", Toast.LENGTH_SHORT).show(); return
        }
        clearAnalysis()
        val request = analysisGeneration
        val bounds = boundary.bounds
        capturePending = true
        val generation = ++captureGeneration
        canvasView.visibility = View.INVISIBLE
        controlBar.setCaptureHidden(true)
        magnifier.grab { bmp ->
            if (!started || generation != captureGeneration) return@grab
            canvasView.visibility = View.VISIBLE
            controlBar.setCaptureHidden(false)
            if (request != analysisGeneration) { capturePending = false; return@grab }
            if (bmp == null) { capturePending = false; Toast.makeText(this, "Cattura non disponibile", Toast.LENGTH_SHORT).show(); return@grab }
            // Copia privata prima che MediaProjection riutilizzi il bitmap. Il calcolo pesante è fuori dal thread UI.
            val l = max(0, bounds.left.toInt()); val t = max(0, bounds.top.toInt())
            val rr = min(min(bmp.width,screenW),bounds.right.toInt()); val bb = min(min(bmp.height,screenH),bounds.bottom.toInt())
            val w = rr-l; val h = bb-t
            if (w < 40 || h < 40) { capturePending = false; return@grab }
            val pixels = runCatching { IntArray(w*h).also { bmp.getPixels(it,0,w,l,t,w,h) } }.getOrNull()
            if (pixels == null) { capturePending = false; return@grab }
            analysisWorker.execute {
                val found = runCatching {
                    // Limita le allocazioni delle trasformate di distanza su schermi ad alta risoluzione.
                    val scale = if (w.toLong()*h > 900_000L) kotlin.math.ceil(kotlin.math.sqrt(w.toDouble()*h/900_000.0)).toInt() else 1
                    val sw = w/scale; val sh = h/scale
                    val reduced = if (scale == 1) pixels else IntArray(sw*sh) { i -> pixels[(i/sw*scale+scale/2)*w+i%sw*scale+scale/2] }
                    val stride = max(1,min(sw,sh)/90)
                    val samples = IntArray(((sw+stride-1)/stride)*((sh+stride-1)/stride))
                    var n = 0
                    for (y in 0 until sh step stride) for (x in 0 until sw step stride) samples[n++] = reduced[y*sw+x]
                    val felt = BallDetector.estimateFelt(samples,n) ?: return@runCatching emptyList<ObservedBall>()
                    val radius = min(sw,sh)/30.0
                    BallDetector.detectAll(reduced,sw,sh,felt,radius).map {
                        ObservedBall(Vec2(it.x*scale+l+scale/2+0.5,it.y*scale+t+scale/2+0.5),it.radius*scale,BallClassification.classify(reduced,sw,sh,it))
                    }
                }.getOrDefault(emptyList())
                uiHandler.post {
                    if (!started || generation != captureGeneration) return@post
                    capturePending = false
                    if (request != analysisGeneration || boundary.bounds != bounds || resizeMode) return@post
                    scanBalls = found; scanBounds = bounds
                    refresh()
                    uiHandler.postDelayed(expireAnalysis, 15000)
                    Toast.makeText(this, "Biglie rilevate: ${found.size}. Stima valida per la scena catturata.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun currentAnalysis(result: com.geooverlay.app.geometry.GeometryResult): DrawingRenderer.Analysis? {
        if (scanBounds != result.bounds || scanBalls.isEmpty()) return null
        val group = when(settings.analysisGroup) { 1 -> BallKind.SOLID; 2 -> BallKind.STRIPE; 3 -> BallKind.BLACK; else -> null }
        val shot = ShotAnalysis.best(result.bounds,scanBalls,result.pockets,group)
        val sim = if (settings.physicsEnabled && shot != null) runCatching {
            ShotAnalysis.simulate(result.bounds,shot,settings.shotStrength.toDouble(),settings.restitution.toDouble(),
                settings.spinAmount.toDouble(),settings.cushionRestitution.toDouble(),if(settings.pocketDetection) result.pockets else emptyList())
        }.getOrNull() else null
        return DrawingRenderer.Analysis(scanBalls,shot,sim)
    }

    private fun applyHandleVisibility() {
        val v = controlsVisible && (!settings.minimalMode || resizeMode)
        val r = v && resizeMode
        cornerHandles.values.forEach { it.setVisible(r) }
        edgeHandles.values.forEach { it.setVisible(r) }
        moveHandle.setVisible(r)
        mainHandle.setVisible(v)
        secondaryHandle.setVisible(v && settings.bankEnabled)
        mainGrip.setVisible(v && settings.offsetGrips)
        secondaryGrip.setVisible(v && settings.offsetGrips && settings.bankEnabled)
    }

    // ---------------------------------------------------------------- aggiornamento in tempo reale

    /** Ricalcola la geometria e riposiziona tutte le zone di tocco. Chiamato a ogni movimento. */
    private fun refresh() {
        val b = boundary.bounds
        val main = targets.mainPoint()
        val result = GeometryEngine.compute(b, main, targets.perimeterT, settings.bounces, (settings.pocketInsetDp * density).toDouble())

        val handleOffset = 40.0 * density
        val movePoint = boundary.moveHandlePoint(handleOffset)
        val gripDist = 72.0 * density
        val mainGripPoint = mainGripPoint(result.mainPoint, gripDist)
        val secGripPoint = secondaryGripPoint(result.secondaryPoint, result.secondarySides, gripDist)
        val showGrips = controlsVisible && settings.offsetGrips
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
                resizeMode = resizeMode,
                bankEnabled = settings.bankEnabled,
                minimalMode = settings.minimalMode && !resizeMode,
                accentPreset = settings.accentPreset,
            ),
            DrawingRenderer.Handles(
                moveHandle = movePoint,
                edges = Edge.values().map { boundary.edgePoint(it) },
                grips = if (showGrips) {
                    listOfNotNull(result.mainPoint to mainGripPoint, if (settings.bankEnabled) result.secondaryPoint to secGripPoint else null)
                } else {
                    emptyList()
                },
            ),
            currentAnalysis(result),
        )

        if (magnifierTarget != 0) {
            val f = if (magnifierTarget == 1) result.mainPoint else result.secondaryPoint
            magnifier.update(f.x, f.y, screenW)
        }

        mainHandle.moveCenterTo(result.mainPoint.x, result.mainPoint.y)
        secondaryHandle.moveCenterTo(result.secondaryPoint.x, result.secondaryPoint.y)
        moveHandle.moveCenterTo(movePoint.x, movePoint.y)
        mainGrip.moveCenterTo(mainGripPoint.x, mainGripPoint.y)
        secondaryGrip.moveCenterTo(secGripPoint.x, secGripPoint.y)
        for ((e, h) in edgeHandles) {
            val p = boundary.edgePoint(e)
            h.moveCenterTo(p.x, p.y)
        }
        for ((c, h) in cornerHandles) {
            val p = boundary.cornerPoint(c)
            h.moveCenterTo(p.x, p.y)
        }
    }

    /** Maniglia del target principale: sotto il target (sopra se manca spazio). */
    private fun mainGripPoint(p: Vec2, d: Double): Vec2 =
        if (p.y + d + 30.0 * density < screenH) Vec2(p.x, p.y + d) else Vec2(p.x, p.y - d)

    /** Maniglia del target sul bordo: fuori dall'area, nella direzione del lato (dentro se manca spazio). */
    private fun secondaryGripPoint(p: Vec2, sides: Set<Side>, d: Double): Vec2 {
        var nx = 0.0
        var ny = 0.0
        if (Side.LEFT in sides) nx -= 1.0
        if (Side.RIGHT in sides) nx += 1.0
        if (Side.TOP in sides) ny -= 1.0
        if (Side.BOTTOM in sides) ny += 1.0
        if (nx == 0.0 && ny == 0.0) ny = 1.0
        val n = Vec2(nx, ny).normalized()
        val out = p + n * d
        val margin = 24.0 * density
        val fits = out.x >= margin && out.x <= screenW - margin && out.y >= margin && out.y <= screenH - margin
        return if (fits) out else p - n * d
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (!started || key == null) return
        if (key in SettingsManager.LAYOUT_KEYS) return // scritte dal servizio stesso durante il trascinamento
        when (key) {
            SettingsManager.K_ASPECT -> boundary.applyAspectRatio(save = true)
            SettingsManager.K_GRIPS -> applyHandleVisibility()
            SettingsManager.K_BANK, SettingsManager.K_MINIMAL -> applyHandleVisibility()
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
        captureGeneration++
        capturePending = false
        canvasView.visibility = View.VISIBLE
        controlBar.setCaptureHidden(false)
        clearAnalysis()
        quickMenu.hide()
        // Ruotando durante il resize, le modifiche non salvate vengono annullate.
        if (resizeMode) setResizeMode(false, save = false)
        val s = screenSize()
        screenW = s.x
        screenH = s.y
        boundary.onScreenSizeChanged(s.x, s.y)
        magnifier.onScreenSizeChanged(s.x, s.y)
        refresh()
    }

    /** Dimensioni reali dello schermo, aggiornate con la rotazione. */
    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        val dm = getSystemService(android.hardware.display.DisplayManager::class.java)
        val display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        return Point().also { display.getRealSize(it) }
    }

    // ---------------------------------------------------------------- notifica / ciclo di vita

    private fun startInForeground(withProjection: Boolean) {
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
        val projType = if (withProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or projType)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                startForeground(NOTIF_ID, notification, projType)
            else -> startForeground(NOTIF_ID, notification)
        }
    }

    override fun onDestroy() {
        captureGeneration++
        capturePending = false
        uiHandler.removeCallbacksAndMessages(null)
        analysisWorker.shutdownNow()
        val wasStarted = started
        started = false
        if (::settings.isInitialized) runCatching { settings.unregister(this) }
        if (wasStarted && ::targets.isInitialized) runCatching { targets.save() }
        if (::controlBar.isInitialized) runCatching { controlBar.detach() }
        if (::mainHandle.isInitialized) runCatching { mainHandle.detach() }
        if (::secondaryHandle.isInitialized) runCatching { secondaryHandle.detach() }
        if (::moveHandle.isInitialized) runCatching { moveHandle.detach() }
        if (::mainGrip.isInitialized) runCatching { mainGrip.detach() }
        if (::secondaryGrip.isInitialized) runCatching { secondaryGrip.detach() }
        edgeHandles.values.forEach { runCatching { it.detach() } }
        cornerHandles.values.forEach { runCatching { it.detach() } }
        if (::quickMenu.isInitialized) runCatching { quickMenu.hide() }
        if (::magnifier.isInitialized) runCatching { magnifier.release() }
        if (::wm.isInitialized && ::canvasView.isInitialized) runCatching { wm.removeViewImmediate(canvasView) }
        stopForeground(STOP_FOREGROUND_REMOVE)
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

        const val EXTRA_PROJ_CODE = "proj_code"
        const val EXTRA_PROJ_DATA = "proj_data"

        /** Avvia l'overlay; con resultCode/data della registrazione schermo attiva anche la lente. */
        fun start(context: Context, resultCode: Int = 0, data: Intent? = null) {
            val i = Intent(context, OverlayService::class.java)
            if (data != null) i.putExtra(EXTRA_PROJ_CODE, resultCode).putExtra(EXTRA_PROJ_DATA, data)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
