package com.geooverlay.app.overlay

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistenza di layout e preferenze (SharedPreferences).
 * Coordinate dell'area in pixel schermo; target principale normalizzato (u, v) in [0,1];
 * target secondario come parametro del perimetro t in [0,1).
 */
class SettingsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- Layout area (−1 = non ancora inizializzata)
    var areaLeft: Float
        get() = prefs.getFloat(K_AREA_L, -1f)
        set(v) = prefs.edit().putFloat(K_AREA_L, v).apply()
    var areaTop: Float
        get() = prefs.getFloat(K_AREA_T, -1f)
        set(v) = prefs.edit().putFloat(K_AREA_T, v).apply()
    var areaWidth: Float
        get() = prefs.getFloat(K_AREA_W, -1f)
        set(v) = prefs.edit().putFloat(K_AREA_W, v).apply()
    var areaHeight: Float
        get() = prefs.getFloat(K_AREA_H, -1f)
        set(v) = prefs.edit().putFloat(K_AREA_H, v).apply()

    /** Area salvata per l'orientamento indicato (null se mai salvata). */
    fun areaFor(landscape: Boolean): FloatArray? {
        val s = if (landscape) SUFFIX_LAND else SUFFIX_PORT
        var l = prefs.getFloat(K_AREA_L + s, -1f)
        var t = prefs.getFloat(K_AREA_T + s, -1f)
        var w = prefs.getFloat(K_AREA_W + s, -1f)
        var h = prefs.getFloat(K_AREA_H + s, -1f)
        if (!w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f) {
            // Compatibilità con le versioni precedenti (un'unica area per entrambi gli orientamenti).
            l = areaLeft; t = areaTop; w = areaWidth; h = areaHeight
        }
        return if (!listOf(l, t, w, h).all { it.isFinite() } || l < 0f || t < 0f || w <= 0f || h <= 0f) null else floatArrayOf(l, t, w, h)
    }

    fun saveAreaFor(landscape: Boolean, l: Float, t: Float, w: Float, h: Float) {
        if (!listOf(l, t, w, h).all { it.isFinite() } || l < 0f || t < 0f || w <= 0f || h <= 0f) return
        val s = if (landscape) SUFFIX_LAND else SUFFIX_PORT
        prefs.edit().putFloat(K_AREA_L + s, l).putFloat(K_AREA_T + s, t)
            .putFloat(K_AREA_W + s, w).putFloat(K_AREA_H + s, h).apply()
    }

    fun saveArea(l: Float, t: Float, w: Float, h: Float) {
        prefs.edit().putFloat(K_AREA_L, l).putFloat(K_AREA_T, t)
            .putFloat(K_AREA_W, w).putFloat(K_AREA_H, h).apply()
    }

    // ---- Target
    var mainU: Float
        get() = prefs.getFloat(K_MAIN_U, 0.5f)
        set(v) = prefs.edit().putFloat(K_MAIN_U, v).apply()
    var mainV: Float
        get() = prefs.getFloat(K_MAIN_V, 0.5f)
        set(v) = prefs.edit().putFloat(K_MAIN_V, v).apply()
    var perimeterT: Float
        get() = prefs.getFloat(K_PERIM_T, 0.125f)
        set(v) = prefs.edit().putFloat(K_PERIM_T, v).apply()

    fun saveTargets(u: Float, v: Float, t: Float) {
        prefs.edit().putFloat(K_MAIN_U, u).putFloat(K_MAIN_V, v).putFloat(K_PERIM_T, t).apply()
    }

    // ---- Preferenze grafiche / geometriche
    var bounces: Int
        get() = prefs.getInt(K_BOUNCES, 2)
        set(v) = prefs.edit().putInt(K_BOUNCES, v.coerceIn(0, MAX_BOUNCES)).apply()

    /** Opacità linee 0..255. */
    var lineAlpha: Int
        get() = prefs.getInt(K_ALPHA, 170)
        set(v) = prefs.edit().putInt(K_ALPHA, v.coerceIn(30, 255)).apply()

    var lineWidthDp: Float
        get() = prefs.getFloat(K_LINE_W, 1.5f)
        set(v) = prefs.edit().putFloat(K_LINE_W, v.coerceIn(0.5f, 6f)).apply()

    /** Rapporto larghezza/altezza; 0 = libero. */
    var aspectRatio: Float
        get() = prefs.getFloat(K_ASPECT, 2f)
        set(v) = prefs.edit().putFloat(K_ASPECT, if (v < 0f) 0f else v).apply()

    /** Fattore di trascinamento dei target (1 = 1:1, 0.25 = precisione fine). */
    var dragSensitivity: Float
        get() = prefs.getFloat(K_SENS, 1f)
        set(v) = prefs.edit().putFloat(K_SENS, v.coerceIn(0.1f, 1f)).apply()

    var showPocketLines: Boolean
        get() = prefs.getBoolean(K_SHOW_POCKETS, true)
        set(v) = prefs.edit().putBoolean(K_SHOW_POCKETS, v).apply()
    var showReflection: Boolean
        get() = prefs.getBoolean(K_SHOW_REFL, true)
        set(v) = prefs.edit().putBoolean(K_SHOW_REFL, v).apply()
    var showBouncePoints: Boolean
        get() = prefs.getBoolean(K_SHOW_HITS, true)
        set(v) = prefs.edit().putBoolean(K_SHOW_HITS, v).apply()
    var showCoordinates: Boolean
        get() = prefs.getBoolean(K_SHOW_COORDS, false)
        set(v) = prefs.edit().putBoolean(K_SHOW_COORDS, v).apply()
    var cornerSnap: Boolean
        get() = prefs.getBoolean(K_SNAP, true)
        set(v) = prefs.edit().putBoolean(K_SNAP, v).apply()

    /** Maniglie sfalsate: i target si trascinano da un punto a lato, così il dito non li copre. */
    var offsetGrips: Boolean
        get() = prefs.getBoolean(K_GRIPS, true)
        set(v) = prefs.edit().putBoolean(K_GRIPS, v).apply()

    /** Posizione dei 6 punti finali: 0 = imbocco delle buche sul bordo, positivo verso l'interno, negativo verso la buca (dp). */
    var pocketInsetDp: Float
        get() = prefs.getFloat(K_POCKET_INSET, 0f)
        set(v) = prefs.edit().putFloat(K_POCKET_INSET, v.coerceIn(-30f, 80f)).apply()

    /** Aggancio automatico del target centrale al centro della biglia più vicina. */
    var autoSnap: Boolean
        get() = prefs.getBoolean(K_AUTOSNAP, true)
        set(v) = prefs.edit().putBoolean(K_AUTOSNAP, v).apply()

    /** Target sponda (sul perimetro) con la sua traiettoria: si può spegnere del tutto. */
    var bankEnabled: Boolean
        get() = prefs.getBoolean(K_BANK, true)
        set(v) = prefs.edit().putBoolean(K_BANK, v).apply()

    /** Lente di ingrandimento durante il trascinamento dei target. */
    var magnifier: Boolean
        get() = prefs.getBoolean(K_MAGNIFIER, true)
        set(v) = prefs.edit().putBoolean(K_MAGNIFIER, v).apply()

    /** Ingrandimento della lente (es. 3 = 3×). */
    var magnifierZoom: Float
        get() = prefs.getFloat(K_MAGNIFIER_ZOOM, 3f)
        set(v) = prefs.edit().putFloat(K_MAGNIFIER_ZOOM, v.coerceIn(1.5f, 8f)).apply()

    /** Riporta area e target ai valori predefiniti (l'overlay attivo si riposiziona). */
    fun resetLayout() {
        prefs.edit()
            .putFloat(K_AREA_L, -1f).putFloat(K_AREA_T, -1f)
            .putFloat(K_AREA_W, -1f).putFloat(K_AREA_H, -1f)
            .apply {
                for (s in listOf(SUFFIX_LAND, SUFFIX_PORT)) {
                    for (k in listOf(K_AREA_L, K_AREA_T, K_AREA_W, K_AREA_H)) remove(k + s)
                }
            }
            .putFloat(K_MAIN_U, 0.5f).putFloat(K_MAIN_V, 0.5f).putFloat(K_PERIM_T, 0.125f)
            .putLong(K_RESET, System.currentTimeMillis())
            .apply()
    }

    fun register(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(l)

    fun unregister(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)

    companion object {
        const val PREFS = "geo_overlay"
        const val MAX_BOUNCES = 8

        const val K_AREA_L = "area_l"
        const val K_AREA_T = "area_t"
        const val K_AREA_W = "area_w"
        const val K_AREA_H = "area_h"
        const val SUFFIX_LAND = "_land"
        const val SUFFIX_PORT = "_port"
        const val K_MAIN_U = "main_u"
        const val K_MAIN_V = "main_v"
        const val K_PERIM_T = "perim_t"
        const val K_BOUNCES = "bounces"
        const val K_ALPHA = "line_alpha"
        const val K_LINE_W = "line_width"
        const val K_ASPECT = "aspect"
        const val K_SENS = "sensitivity"
        const val K_SHOW_POCKETS = "show_pocket_lines"
        const val K_SHOW_REFL = "show_reflection"
        const val K_SHOW_HITS = "show_hits"
        const val K_SHOW_COORDS = "show_coords"
        const val K_SNAP = "corner_snap"
        const val K_GRIPS = "offset_grips"
        const val K_POCKET_INSET = "pocket_inset"
        const val K_MAGNIFIER = "magnifier"
        const val K_AUTOSNAP = "auto_snap"
        const val K_BANK = "bank_enabled"
        const val K_MAGNIFIER_ZOOM = "magnifier_zoom"
        const val K_RESET = "reset_token"

        /** Chiavi che il servizio aggiorna da solo durante il trascinamento (da ignorare nel listener). */
        val LAYOUT_KEYS = setOf(K_AREA_L, K_AREA_T, K_AREA_W, K_AREA_H, K_MAIN_U, K_MAIN_V, K_PERIM_T) +
            listOf(SUFFIX_LAND, SUFFIX_PORT).flatMap { s -> listOf(K_AREA_L, K_AREA_T, K_AREA_W, K_AREA_H).map { it + s } }
    }
}
