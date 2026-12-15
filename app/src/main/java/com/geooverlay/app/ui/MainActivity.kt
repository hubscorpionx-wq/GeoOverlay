package com.geooverlay.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.geooverlay.app.overlay.OverlayService
import com.geooverlay.app.overlay.SettingsManager
import java.util.Locale

/**
 * Schermata principale con tre schede: Home (avvio e scorciatoie), Impostazioni e Guida.
 * Ogni modifica viene salvata subito e l'overlay attivo si aggiorna in tempo reale.
 */
class MainActivity : Activity() {

    private companion object {
        const val REQ_PROJECTION = 42

        val BG = Color.rgb(15, 17, 21)
        val CARD = Color.rgb(26, 29, 36)
        val CARD_STROKE = Color.rgb(38, 42, 52)
        val ACCENT = Color.rgb(124, 92, 255)
        val ACCENT_2 = Color.rgb(60, 200, 255)
        val TEXT = Color.rgb(236, 238, 242)
        val SUB = Color.rgb(154, 160, 170)
        val GREEN = Color.rgb(70, 210, 130)
        val RED = Color.rgb(255, 95, 95)
    }

    private lateinit var settings: SettingsManager
    private lateinit var content: FrameLayout
    private val tabViews = ArrayList<TextView>()
    private var currentTab = 0

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        window.statusBarColor = BG
        window.navigationBarColor = CARD

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(bottomBar())
        setContentView(root)
        showTab(0)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        if (currentTab == 0) showTab(0)
    }

    // ---------------------------------------------------------------- avvio overlay

    private fun toggleOverlay() {
        if (OverlayService.isRunning) {
            OverlayService.stop(this)
        } else if (Settings.canDrawOverlays(this)) {
            // Aggancio alle biglie e area automatica hanno bisogno del permesso di registrazione schermo.
            val mpm = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
            return
        }
        content.postDelayed({ if (currentTab == 0) showTab(0) }, 350)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 73) {
            if (resultCode == RESULT_OK && data?.data != null) {
                try {
                    val bitmap = contentResolver.openInputStream(data.data!!)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                    if (bitmap != null) {
                        val scale = minOf(1f, 1280f / maxOf(bitmap.width, bitmap.height))
                        val sample = android.graphics.Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * scale).toInt()), maxOf(1, (bitmap.height * scale).toInt()), true)
                        val w = sample.width
                        val h = sample.height
                        val pixels = IntArray(w * h)
                        sample.getPixels(pixels, 0, w, 0, 0, w, h)
                        val bounds = com.geooverlay.app.vision.TableDetector.detect(pixels, w, h, w / 2, h / 2)
                        val annotated = sample.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                        val canvas = android.graphics.Canvas(annotated)
                        val pen = android.graphics.Paint(3).apply { color = Color.CYAN; strokeWidth = 2f; style = android.graphics.Paint.Style.STROKE }
                        if (bounds != null) canvas.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), pen)
                        var detected = 0
                        val inventory = linkedMapOf<String, Int>()
                        if (bounds != null) {
                            val samples = IntArray(w * h)
                            var n = 0
                            for (y in bounds.top.coerceAtLeast(0) until bounds.bottom.coerceAtMost(h) step 3)
                                for (x in bounds.left.coerceAtLeast(0) until bounds.right.coerceAtMost(w) step 3)
                                    samples[n++] = pixels[y * w + x]
                            val felt = com.geooverlay.app.vision.BallDetector.estimateFelt(samples, n)
                            if (felt != null) {
                                val radius = (bounds.right - bounds.left) / 66.0
                                val step = maxOf(4, radius.toInt())
                                val seen = ArrayList<Pair<Double, Double>>()
                                val hsv = FloatArray(3)
                                for (y in bounds.top until bounds.bottom step step) for (x in bounds.left until bounds.right step step) {
                                    val l = maxOf(0, x - step)
                                    val t = maxOf(0, y - step)
                                    val cw = minOf(w - l, step * 2 + 1)
                                    val ch = minOf(h - t, step * 2 + 1)
                                    if (cw < 3 || ch < 3) continue
                                    val crop = IntArray(cw * ch) { i -> pixels[(t + i / cw) * w + l + i % cw] }
                                    val b = com.geooverlay.app.vision.BallDetector.detect(crop, cw, ch, (x-l).toDouble(), (y-t).toDouble(), radius * 1.4, felt, openRadius = 1) ?: continue
                                    if (!b.isReliable || b.radius !in radius * 0.78..radius * 1.35) continue
                                    val bx = b.x + l
                                    val by = b.y + t
                                    if (bx < bounds.left + radius * 0.65 || bx > bounds.right - radius * 0.65 || by < bounds.top + radius * 0.65 || by > bounds.bottom - radius * 0.65) continue
                                    if (seen.any { kotlin.math.hypot(it.first-bx,it.second-by) < radius * 1.5 }) continue
                                    seen.add(bx to by)
                                    var white = 0
                                    var dark = 0
                                    var colored = 0
                                    var rimWhite = 0
                                    var rimTotal = 0
                                    var total = 0
                                    val rr = b.radius * 0.8
                                    for (iy in (by-rr).toInt().coerceAtLeast(0)..(by+rr).toInt().coerceAtMost(h-1))
                                        for (ix in (bx-rr).toInt().coerceAtLeast(0)..(bx+rr).toInt().coerceAtMost(w-1)) {
                                            if (kotlin.math.hypot(ix-bx,iy-by)>rr) continue
                                            com.geooverlay.app.vision.BallDetector.hsv(pixels[iy*w+ix],hsv)
                                            total++
                                            if (hsv[1]<0.25f && hsv[2]>0.65f) white++
                                            if (hsv[2]<0.38f) dark++
                                            if (hsv[1]>0.38f && hsv[2]>0.30f) colored++
                                            if (kotlin.math.hypot(ix-bx,iy-by)>b.radius*0.52) {
                                                rimTotal++
                                                if (hsv[1]<0.30f && hsv[2]>0.62f) rimWhite++
                                            }
                                        }
                                    val label = when {
                                        total == 0 -> "?"
                                        dark.toDouble()/total > 0.40 && colored.toDouble()/total < 0.18 -> "8?"
                                        white.toDouble()/total > 0.32 && colored.toDouble()/total < 0.22 -> "Bianca?"
                                        rimWhite.toDouble()/maxOf(1,rimTotal) > 0.19 -> "Spezzata?"
                                        else -> "Intera?"
                                    }
                                    pen.color = Color.YELLOW
                                    pen.style = android.graphics.Paint.Style.STROKE
                                    canvas.drawCircle(bx.toFloat(),by.toFloat(),b.radius.toFloat(),pen)
                                    pen.style = android.graphics.Paint.Style.FILL
                                    pen.textSize = 15f
                                    canvas.drawText(label,bx.toFloat(),(by-b.radius-3).toFloat(),pen)
                                    detected++
                                    inventory[label] = (inventory[label] ?: 0) + 1
                                }
                            }
                        }
                        val image = android.widget.ImageView(this).apply {
                            setImageBitmap(annotated)
                            adjustViewBounds = true
                            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        }
                        android.app.AlertDialog.Builder(this@MainActivity)
                            .setTitle(if (bounds != null) "Biglie candidate: $detected" else "Tavolo non riconosciuto")
                            .setView(image)
                            .setMessage(if (inventory.isEmpty()) "Nessuna biglia riconosciuta con affidabilità." else inventory.entries.joinToString("\n") { "${it.key}: ${it.value}" } + "\nClassificazione indicativa; verifica visivamente dopo la partita.")
                            .setPositiveButton("Chiudi", null)
                            .show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Impossibile aprire immagine", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            OverlayService.start(this, resultCode, data)
        } else {
            Toast.makeText(this, "Aggancio e area automatica disattivati: permesso non concesso", Toast.LENGTH_SHORT).show()
            OverlayService.start(this)
        }
        content.postDelayed({ if (currentTab == 0) showTab(0) }, 450)
    }

    // ---------------------------------------------------------------- schede

    private fun bottomBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CARD)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }
        val items = listOf("⌂" to "Home", "⚙" to "Impostazioni", "?" to "Guida")
        items.forEachIndexed { i, (icon, name) ->
            val tab = TextView(this).apply {
                text = "$icon\n$name"
                gravity = Gravity.CENTER
                textSize = 12f
                setPadding(0, dp(6f), 0, dp(6f))
                setOnClickListener { showTab(i) }
            }
            tabViews.add(tab)
            bar.addView(tab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return bar
    }

    private fun showTab(i: Int) {
        currentTab = i
        tabViews.forEachIndexed { k, t ->
            val on = k == i
            t.setTextColor(if (on) TEXT else SUB)
            t.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            t.background = if (on) rounded(Color.argb(40, 124, 92, 255), 14f) else null
        }
        val page = when (i) {
            0 -> homePage()
            1 -> settingsPage()
            else -> guidePage()
        }
        content.removeAllViews()
        content.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        })
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18f), dp(22f), dp(18f), dp(24f))
    }

    // ---------------------------------------------------------------- Home

    private fun homePage(): View {
        val p = page()
        p.addView(text("GeoOverlay", 28f, TEXT, bold = true))
        p.addView(text("Linee guida e geometria sopra qualsiasi app", 14f, SUB).apply { setPadding(0, dp(2f), 0, dp(18f)) })

        val canDraw = Settings.canDrawOverlays(this)
        val running = OverlayService.isRunning

        val status = card()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (running) GREEN else if (canDraw) SUB else RED)
            }
            layoutParams = LinearLayout.LayoutParams(dp(12f), dp(12f)).apply { rightMargin = dp(12f) }
        })
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(if (running) "Overlay attivo" else "Overlay spento", 17f, TEXT, bold = true))
            addView(text(
                when {
                    !canDraw -> "Serve il permesso \"Mostra sopra altre app\""
                    running -> "Usa la barra flottante per controllarlo"
                    else -> "Pronto per partire"
                }, 13f, SUB,
            ))
        })
        status.addView(row)
        p.addView(status)

        if (!canDraw) {
            p.addView(primaryButton("Concedi permesso overlay", ACCENT_2) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
        }
        p.addView(primaryButton(if (running) "Ferma overlay" else "Avvia overlay", if (running) RED else ACCENT) {
            toggleOverlay()
        }.apply { alpha = if (canDraw) 1f else 0.4f; isEnabled = canDraw })
        p.addView(text("All'avvio Android chiede di registrare lo schermo: scegli \"Schermo intero\". Serve per l'aggancio alle biglie e l'area automatica; le immagini non vengono salvate né inviate.", 12f, SUB).apply {
            setPadding(dp(4f), dp(8f), dp(4f), dp(18f))
        })

        p.addView(primaryButton("Importa immagine", ACCENT_2) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }, 73)
        })
        p.addView(sectionTitle("Scorciatoie"))
        val quick = card()
        quick.addView(switchRow("Target sponda e traiettoria", "Il cerchio azzurro sul bordo con i rimbalzi", settings.bankEnabled) { settings.bankEnabled = it })
        quick.addView(divider())
        quick.addView(switchRow("Linee verso le buche", "6 linee blu dal target centrale", settings.showPocketLines) { settings.showPocketLines = it })
        quick.addView(divider())
        quick.addView(switchRow("Aggancio alle biglie", "Il target centrale si centra sulla biglia più vicina", settings.autoSnap) { settings.autoSnap = it })
        p.addView(quick)
        return p
    }

    // ---------------------------------------------------------------- Impostazioni

    private fun settingsPage(): View {
        val p = page()
        p.addView(text("Impostazioni", 26f, TEXT, bold = true).apply { setPadding(0, 0, 0, dp(14f)) })

        p.addView(sectionTitle("Sponda"))
        val bank = card()
        bank.addView(switchRow("Target sponda e traiettoria", "Mostra il target sul bordo e i rimbalzi", settings.bankEnabled) { settings.bankEnabled = it })
        bank.addView(divider())
        bank.addView(sliderRow("Sponde", 1, SettingsManager.MAX_BOUNCES + 1, settings.bounces + 1, { "$it" }) { settings.bounces = it - 1 })
        bank.addView(divider())
        bank.addView(switchRow("Punti di rimbalzo", "Pallino su ogni sponda colpita", settings.showBouncePoints) { settings.showBouncePoints = it })
        bank.addView(divider())
        bank.addView(switchRow("Aggancio agli angoli", "Il target sponda si ferma esatto sugli angoli", settings.cornerSnap) { settings.cornerSnap = it })
        p.addView(bank)

        p.addView(sectionTitle("Buche"))
        val pockets = card()
        pockets.addView(switchRow("Linee verso le buche", "6 linee dal target centrale all'imbocco delle buche", settings.showPocketLines) { settings.showPocketLines = it })
        pockets.addView(divider())
        pockets.addView(sliderRow("Posizione pallini", -30, 80, settings.pocketInsetDp.toInt(), {
            when {
                it == 0 -> "imbocco"
                it > 0 -> "+$it dp verso il centro"
                else -> "$it dp dentro la buca"
            }
        }) { settings.pocketInsetDp = it.toFloat() })
        p.addView(pockets)

        p.addView(sectionTitle("Target centrale"))
        val main = card()
        main.addView(switchRow("Aggancio alle biglie", "Tocca o rilascia il target vicino a una biglia", settings.autoSnap) { settings.autoSnap = it })
        main.addView(divider())
        main.addView(switchRow("Maniglie sfalsate", "Trascini da un anello a lato: il dito non copre il target", settings.offsetGrips) { settings.offsetGrips = it })
        main.addView(divider())
        main.addView(sliderRow("Sensibilità trascinamento", 10, 100, (settings.dragSensitivity * 100).toInt(), { "$it%" }) { settings.dragSensitivity = it / 100f })
        p.addView(main)

        p.addView(sectionTitle("Aspetto"))
        val look = card()
        look.addView(sliderRow("Opacità linee", 30, 255, settings.lineAlpha, { (it * 100 / 255).toString() + "%" }) { settings.lineAlpha = it })
        look.addView(divider())
        look.addView(sliderRow("Spessore linee", 1, 12, (settings.lineWidthDp * 2).toInt(), { String.format(Locale.US, "%.1f dp", it / 2f) }) { settings.lineWidthDp = it / 2f })
        look.addView(divider())
        look.addView(switchRow("Coordinate dei target", "Mostra la posizione in pixel sotto l'area", settings.showCoordinates) { settings.showCoordinates = it })
        p.addView(look)

        p.addView(sectionTitle("Area"))
        val area = card()
        area.addView(text("Proporzioni", 15f, TEXT, bold = true))
        area.addView(text("Usate quando ridimensioni dagli angoli. ▣ e i lati le rendono libere.", 12f, SUB).apply { setPadding(0, dp(2f), 0, dp(10f)) })
        area.addView(aspectChips())
        area.addView(divider())
        area.addView(primaryButton("Reimposta area e target", CARD_STROKE) {
            settings.resetLayout()
            Toast.makeText(this, "Posizioni reimpostate", Toast.LENGTH_SHORT).show()
        })
        p.addView(area)
        return p
    }

    private fun aspectChips(): View {
        val presets = listOf("Libera" to 0f, "2:1" to 2f, "16:9" to 16f / 9f, "4:3" to 4f / 3f, "1:1" to 1f)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val views = ArrayList<TextView>()
        fun paint() {
            val cur = settings.aspectRatio
            presets.forEachIndexed { i, (_, r) ->
                val on = kotlin.math.abs(r - cur) < 0.001f
                views[i].setTextColor(if (on) Color.WHITE else SUB)
                views[i].background = rounded(if (on) ACCENT else CARD_STROKE, 16f)
            }
        }
        presets.forEach { (label, ratio) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                setOnClickListener {
                    settings.aspectRatio = ratio
                    paint()
                }
            }
            views.add(chip)
            chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6f) })
        }
        paint()
        box.addView(chips)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        val input = EditText(this).apply {
            hint = "Personalizzata, es. 1.85"
            setHintTextColor(SUB)
            setTextColor(TEXT)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            background = rounded(CARD_STROKE, 12f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8f) }
        }
        val apply = TextView(this).apply {
            text = "Applica"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
            background = rounded(ACCENT, 12f)
            setOnClickListener {
                val v = input.text.toString().replace(',', '.').toFloatOrNull()
                if (v == null || v < 0.2f || v > 6f) {
                    input.setTextColor(RED)
                } else {
                    input.setTextColor(TEXT)
                    settings.aspectRatio = v
                    paint()
                }
            }
        }
        row.addView(input)
        row.addView(apply)
        box.addView(row)
        return box
    }

    // ---------------------------------------------------------------- Guida

    private fun guidePage(): View {
        val p = page()
        p.addView(text("Guida", 26f, TEXT, bold = true))
        p.addView(text("Come funziona GeoOverlay e cosa fa ogni pulsante", 14f, SUB).apply { setPadding(0, dp(2f), 0, dp(14f)) })

        p.addView(guideCard("🚀", "Primo avvio", listOf(
            "Nella Home tocca \"Concedi permesso overlay\" e attiva \"Mostra sopra altre app\".",
            "Tocca \"Avvia overlay\": Android chiede di registrare lo schermo, scegli \"Schermo intero\".",
            "Apri il gioco: l'overlay resta sopra, con la barra flottante in alto.",
        )))

        p.addView(guideCard("🎛", "La barra flottante", listOf(
            "✥  Trascinala per spostare la barra. Un tocco la riduce o la espande.",
            "◉  Riduce o espande la barra. Target e maniglie restano attivi.",
            "⤢  Modalità resize: compaiono angoli, lati e maniglia per spostare l'area. ✓ Salva, ↺ Annulla.",
            "▣  Area automatica: riconosce il tavolo e mette l'area sul bordo interno delle sponde.",
            "≡  Menu rapido: target sponda on/off, numero di sponde, linee, aggancio, maniglie.",
            "◀ ▶  Spostano il target sponda di 1 pixel lungo il bordo. Tenendo premuto accelerano.",
            "⚙  Apre questa app.   ✕  Chiude l'overlay.",
        )))

        p.addView(guideCard("🎯", "Target centrale (mirino giallo)", listOf(
            "Trascinalo dove vuoi dentro l'area, oppure trascina l'anello collegato con la linea tratteggiata: così il dito non lo copre.",
            "Aggancio: rilascialo vicino a una biglia e si centra da solo sulla più vicina. Con biglie attaccate tra loro resta dove lo metti.",
            "Da lui partono le 6 linee blu verso l'imbocco delle buche.",
        )))

        p.addView(guideCard("🔵", "Target sponda (cerchio azzurro)", listOf(
            "Scorre solo lungo il bordo dell'area, angoli compresi.",
            "La linea azzurra va dal target centrale alla sponda; da lì le linee arancioni mostrano i rimbalzi.",
            "Quante sponde mostrare e se vederlo del tutto si sceglie dal menu rapido ≡ o in Impostazioni.",
        )))

        p.addView(guideCard("▭", "Sistemare l'area", listOf(
            "Il modo più veloce: apri il tavolo nel gioco e tocca ▣.",
            "Per ritoccare: tocca ⤢, trascina angoli o lati, poi ✓ Salva.",
            "Verticale e orizzontale hanno ognuno la propria area salvata: ruotando il telefono ritrovi quella giusta.",
        )))

        p.addView(guideCard("💡", "Consigli", listOf(
            "Per posizionamenti finissimi abbassa \"Sensibilità trascinamento\" al 30–50%.",
            "Se le linee disturbano, abbassa l'opacità o lo spessore in Impostazioni.",
            "Se l'area automatica sbaglia, rifalla con il tavolo libero da menu o finestre del gioco.",
        )))
        return p
    }

    private fun guideCard(icon: String, title: String, lines: List<String>): View {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = icon
            textSize = 18f
            gravity = Gravity.CENTER
            background = rounded(Color.argb(45, 124, 92, 255), 12f)
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { rightMargin = dp(12f) }
        })
        head.addView(text(title, 16f, TEXT, bold = true))
        c.addView(head)
        lines.forEach { line ->
            c.addView(text("•  $line", 13.5f, Color.rgb(205, 209, 216)).apply {
                setPadding(0, dp(8f), 0, 0)
                setLineSpacing(dp(2f).toFloat(), 1f)
            })
        }
        return c
    }

    // ---------------------------------------------------------------- componenti

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        cornerRadius = radiusDp * resources.displayMetrics.density
        setColor(color)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun sectionTitle(s: String) = text(s.uppercase(Locale.ITALIAN), 12f, SUB, bold = true).apply {
        letterSpacing = 0.08f
        setPadding(dp(4f), dp(14f), 0, dp(8f))
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = 18f * resources.displayMetrics.density
            setColor(CARD)
            setStroke(dp(1f), CARD_STROKE)
        }
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12f)
        }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(CARD_STROKE)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(10f)
            bottomMargin = dp(10f)
        }
    }

    private fun primaryButton(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
        background = rounded(color, 16f)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10f)
        }
    }

    private fun switchRow(title: String, desc: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(text(title, 15f, TEXT, bold = true))
        texts.addView(text(desc, 12f, SUB).apply { setPadding(0, dp(2f), dp(8f), 0) })
        val sw = Switch(this).apply {
            isChecked = value
            setOnCheckedChangeListener { _, c -> onChange(c) }
        }
        row.addView(texts)
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun sliderRow(title: String, min: Int, max: Int, value: Int, format: (Int) -> String, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(title, 15f, TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val valueView = text(format(value.coerceIn(min, max)), 13f, ACCENT_2, bold = true)
        head.addView(valueView)
        box.addView(head)
        box.addView(SeekBar(this).apply {
            this.max = max - min
            progress = value.coerceIn(min, max) - min
            setPadding(0, dp(10f), 0, dp(4f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    valueView.text = format(p + min)
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return box
    }
}
