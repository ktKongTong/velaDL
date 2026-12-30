package dev.koft.veladl.player

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight SharedPreferences store for playback resume positions and long-press boost speed,
 * avoiding any Room schema migration.
 */
class PlayerPositionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadPosition(key: String, durationMs: Long = 0L): Long {
        if (key.isBlank()) return 0L
        val saved = prefs.getLong(positionPrefKey(key), 0L)
        if (saved < MIN_RESUME_MS) return 0L
        if (durationMs > 0L && saved >= (durationMs * MAX_RESUME_RATIO).toLong()) return 0L
        return saved
    }

    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        if (key.isBlank()) return
        val editor = prefs.edit()
        if (positionMs < MIN_RESUME_MS || (durationMs > 0L && positionMs >= (durationMs * MAX_RESUME_RATIO).toLong())) {
            editor.remove(positionPrefKey(key))
        } else {
            editor.putLong(positionPrefKey(key), positionMs)
        }
        editor.apply()
    }

    fun loadLongPressSpeed(): Float =
        prefs.getFloat(KEY_LONG_PRESS_SPEED, DEFAULT_LONG_PRESS_SPEED)
            .coerceIn(1.25f, 4.0f)

    fun saveLongPressSpeed(speed: Float) {
        prefs.edit()
            .putFloat(KEY_LONG_PRESS_SPEED, speed.coerceIn(1.25f, 4.0f))
            .apply()
    }

    fun loadSubtitleStyle(): SubtitleStyleConfig = SubtitleStyleConfig(
        preset = SubtitleStylePreset.fromName(prefs.getString(KEY_SUBTITLE_PRESET, null)),
        fontSizeSp = prefs.getFloat(KEY_SUBTITLE_FONT_SIZE_SP, SubtitleStyleConfig.DEFAULT_FONT_SIZE_SP),
        bottomMarginPercent = prefs.getFloat(
            KEY_SUBTITLE_BOTTOM_MARGIN,
            SubtitleStyleConfig.DEFAULT_BOTTOM_MARGIN_PERCENT,
        ),
        applyEmbeddedStyles = prefs.getBoolean(KEY_SUBTITLE_APPLY_EMBEDDED, true),
    ).sanitized()

    fun saveSubtitleStyle(style: SubtitleStyleConfig) {
        val safe = style.sanitized()
        prefs.edit()
            .putString(KEY_SUBTITLE_PRESET, safe.preset.name)
            .putFloat(KEY_SUBTITLE_FONT_SIZE_SP, safe.fontSizeSp)
            .putFloat(KEY_SUBTITLE_BOTTOM_MARGIN, safe.bottomMarginPercent)
            .putBoolean(KEY_SUBTITLE_APPLY_EMBEDDED, safe.applyEmbeddedStyles)
            .apply()
    }

    private fun positionPrefKey(key: String): String = "pos_${key.hashCode()}_${key.takeLast(12)}"

    companion object {
        private const val PREFS_NAME = "vela_player_prefs"
        private const val KEY_LONG_PRESS_SPEED = "long_press_speed"
        private const val KEY_SUBTITLE_PRESET = "subtitle_style_preset"
        private const val KEY_SUBTITLE_FONT_SIZE_SP = "subtitle_font_size_sp"
        private const val KEY_SUBTITLE_BOTTOM_MARGIN = "subtitle_bottom_margin"
        private const val KEY_SUBTITLE_APPLY_EMBEDDED = "subtitle_apply_embedded_styles"
        private const val DEFAULT_LONG_PRESS_SPEED = 2.0f
        private const val MIN_RESUME_MS = 5_000L
        private const val MAX_RESUME_RATIO = 0.97f
    }
}
