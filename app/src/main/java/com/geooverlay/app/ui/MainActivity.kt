package com.geooverlay.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.geooverlay.app.overlay.OverlayService
import com.geooverlay.app.overlay.SettingsManager
import java.util.Locale

/**
 * Schermata di avvio e impostazioni. Le modifiche vengono salvate subito e
 * l'overlay attivo si aggiorna in tempo reale tramite il listener delle preferenze.
 */
class MainActivity : Activity() {

    private companion object {
        const val REQ_PROJECTION = 42
    }

    private lateinit var settings: SettingsManager
    private lateinit var status: TextView
    private lateinit var permButton: Button
    private lateinit var startButton: Button

    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val canDraw = Settings.canDrawOverlays(this)
        permButton.visibility = if (canDraw) View.GONE else View.VISIBLE
        startButton.isEnabled = canDraw
        startButton.text = if (OverlayService.isRunning) "Ferma overlay" else "Avvia overlay"
        status.text = when {
            !canDraw -> "Serve il permesso \"Mostra sopra altre app\"."
            OverlayService.isRunning -> "Overlay attivo."
            else -> "Pronto."
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            OverlayService.start(this, resultCode, data)
        } else {
            Toast.makeText(this, "Lente disattivata: permesso non concesso", Toast.LENGTH_SHORT).show()
            OverlayService.start(this)
        }
        startButton.postDelayed({ updateStatus() }, 400)
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 2)
        }

        col.addView(TextView(this).apply {
            text = "GeoOverlay"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
        })
        status = TextView(this).apply { setPadding(0, pad / 2, 0, pad / 2) }
        col.addView(status)

        permButton = Button(this).apply {
            text = "Concedi permesso overlay"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        col.addView(permButton)

        startButton = Button(this).apply {
            setOnClickListener {
                if (OverlayService.isRunning) {
                    OverlayService.stop(this@MainActivity)
                } else if (Settings.canDrawOverlays(this@MainActivity)) {
                    if (settings.magnifier || settings.autoSnap) {
                        // Lente e aggancio alle biglie hanno bisogno del permesso di registrazione schermo.
                        val mpm = getSystemService(MediaProjectionManager::class.java)
                        @Suppress("DEPRECATION")
                        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
                    } else {
                        OverlayService.start(this@MainActivity)
                    }
                }
                postDelayed({ updateStatus() }, 300)
            }
        }
        col.addView(startButton)

        // --- Geometria
        col.addView(header("Geometria"))
        col.addView(slider("Rimbalzi sulle pareti", 0, SettingsManager.MAX_BOUNCES, settings.bounces,
            { "$it" }) { settings.bounces = it })
        col.addView(check("Linee verso le 6 buche (4 angoli + 2 lati)", settings.showPocketLines) { settings.showPocketLines = it })
        col.addView(slider("Pallini: 0 = imbocco delle buche (+ verso il centro, − dentro la buca)", -30, 80, settings.pocketInsetDp.toInt(),
            { "$it dp" }) { settings.pocketInsetDp = it.toFloat() })
        col.addView(check("Traiettoria di rimbalzo (azzurro, poi arancione)", settings.showReflection) { settings.showReflection = it })
        col.addView(check("Punti di rimbalzo", settings.showBouncePoints) { settings.showBouncePoints = it })
        col.addView(check("Aggancio agli angoli per il target sul perimetro", settings.cornerSnap) { settings.cornerSnap = it })
        col.addView(check("Mostra coordinate dei target", settings.showCoordinates) { settings.showCoordinates = it })

        // --- Aspetto
        col.addView(header("Aspetto"))
        col.addView(slider("Opacità linee", 30, 255, settings.lineAlpha,
            { "${(it * 100 / 255)}%" }) { settings.lineAlpha = it })
        col.addView(slider("Spessore linee", 1, 12, (settings.lineWidthDp * 2).toInt(),
            { String.format(Locale.US, "%.1f dp", it / 2f) }) { settings.lineWidthDp = it / 2f })

        // --- Precisione
        col.addView(header("Precisione"))
        col.addView(slider("Sensibilità trascinamento target", 10, 100, (settings.dragSensitivity * 100).toInt(),
            { "$it%" }) { settings.dragSensitivity = it / 100f })
        col.addView(check("Maniglie sfalsate: trascina i target da un anello a lato, così il dito non li copre",
            settings.offsetGrips) { settings.offsetGrips = it })
        col.addView(check("Aggancio automatico: tocca o rilascia il target centrale su una biglia e si centra da solo",
            settings.autoSnap) { settings.autoSnap = it })
        col.addView(check("Lente di ingrandimento mentre trascini un target", settings.magnifier) { settings.magnifier = it })
        col.addView(slider("Ingrandimento lente", 15, 80, (settings.magnifierZoom * 10).toInt(),
            { String.format(Locale.US, "%.1f×", it / 10f) }) { settings.magnifierZoom = it / 10f })
        col.addView(note("Lente e aggancio usano il permesso di registrazione schermo: all'avvio scegli \"Schermo intero\". " +
            "Le immagini restano in memoria solo per la lente e il riconoscimento delle biglie: non vengono salvate né inviate. " +
            "L'aggancio funziona sulle biglie isolate; con biglie attaccate tra loro il target resta dove lo metti."))
        col.addView(note("Sotto il 100% il target si muove meno del dito, per posizionamenti fini. " +
            "Le frecce ◀ ▶ della barra spostano il target sul perimetro di 1 px per tocco."))

        // --- Proporzioni
        col.addView(header("Proporzioni area"))
        col.addView(aspectSelector())
        col.addView(note("Per spostare o ridimensionare l'area tocca ⤢ nella barra, poi ✓ Salva o ↺ Annulla. " +
            "Verticale e orizzontale hanno ognuno la propria area salvata. " +
            "Trascinando un singolo lato le proporzioni diventano libere."))

        col.addView(Button(this).apply {
            text = "Reimposta area e target"
            setOnClickListener {
                settings.resetLayout()
                Toast.makeText(this@MainActivity, "Posizioni reimpostate", Toast.LENGTH_SHORT).show()
            }
        })

        col.addView(header("Uso"))
        col.addView(note(
            "• Trascina il cerchio grande (giallo al centro) per il target principale.\n" +
                "• Trascina il cerchio piccolo (azzurro al centro) lungo il bordo: resta sempre sul perimetro.\n" +
                "• Tocca ⤢ nella barra per spostare e ridimensionare l'area, poi ✓ per salvare.\n" +
                "• ◉ riduce o espande la barra (maniglie e target restano attivi).\n" +
                "• ▣ adatta l'area al tavolo riconosciuto sullo schermo."
        ))

        return ScrollView(this).apply { addView(col) }
    }

    private fun header(t: String) = TextView(this).apply {
        text = t
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, pad, 0, pad / 3)
    }

    private fun note(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        alpha = 0.75f
        setPadding(0, pad / 4, 0, pad / 4)
    }

    private fun check(label: String, value: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label
        isChecked = value
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    private fun slider(
        label: String, min: Int, max: Int, value: Int,
        format: (Int) -> String, onChange: (Int) -> Unit,
    ): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this)
        fun show(v: Int) { title.text = "$label: ${format(v)}" }
        show(value.coerceIn(min, max))
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value.coerceIn(min, max) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    show(p + min)
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(title)
        box.addView(bar)
        return box
    }

    private fun aspectSelector(): View {
        val presets = listOf("Libera" to 0f, "2 : 1" to 2f, "16 : 9" to 16f / 9f, "4 : 3" to 4f / 3f, "1 : 1" to 1f)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val current = settings.aspectRatio
        var matched = false
        presets.forEachIndexed { i, (label, ratio) ->
            val rb = RadioButton(this).apply { text = label; id = 1000 + i }
            group.addView(rb)
            if (kotlin.math.abs(ratio - current) < 0.001f) { rb.isChecked = true; matched = true }
        }
        group.setOnCheckedChangeListener { _, id ->
            val idx = id - 1000
            if (idx in presets.indices) settings.aspectRatio = presets[idx].second
        }
        box.addView(group)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            hint = "Personalizzata, es. 1.85"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            if (!matched && current > 0f) setText(String.format(Locale.US, "%.3f", current))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val apply = Button(this).apply {
            text = "Applica"
            setOnClickListener {
                val v = input.text.toString().replace(',', '.').toFloatOrNull()
                if (v == null || v < 0.2f || v > 6f) {
                    input.setTextColor(Color.RED)
                } else {
                    input.setTextColor(Color.WHITE)
                    group.clearCheck()
                    settings.aspectRatio = v
                }
            }
        }
        row.addView(input)
        row.addView(apply)
        box.addView(row)
        return box
    }
}
