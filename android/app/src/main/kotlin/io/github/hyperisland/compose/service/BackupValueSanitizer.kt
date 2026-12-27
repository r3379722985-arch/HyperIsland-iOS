package io.github.hyperisland.compose.service

import io.github.hyperisland.utils.IslandBehaviorConfig
import io.github.hyperisland.utils.IslandWidthPreferences
import io.github.hyperisland.xposed.hook.SystemUI.extensions.SmoothIslandMath

/**
 * Pure-JVM value sanitization helper for backup JSON imports.
 *
 * Returns a normalized/clamped value for valid entries, or `null` when an individual
 * entry is corrupted or type-mismatched so callers can safely skip it instead of
 * aborting the entire backup import.
 */
internal object BackupValueSanitizer {
    private val HEX_COLOR_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
    private val VALID_DEFAULT_APP_STRATEGIES = setOf("manual", "messaging_only", "all_apps")
    private val VALID_OUTLINE_STYLES = setOf("default", "subtle_light", "crisp_white", "tinted_dark")

    fun sanitizePrimitive(key: String, value: Any?): Any? {
        if (value == null) return null
        if (value !is Boolean && value !is String && value !is Number) return null
        return when (key) {
            "pref_smooth_island_smoothing" -> (value as? Number)?.toDouble()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(
                    SmoothIslandMath.MIN_SMOOTHING.toDouble(),
                    SmoothIslandMath.MAX_SMOOTHING.toDouble(),
                )
            "pref_status_bar_icon_scale" -> (value as? Number)?.toLong()?.coerceIn(70L, 130L)
            "pref_status_bar_icon_offset_x" -> (value as? Number)?.toLong()?.coerceIn(-24L, 24L)
            "pref_status_bar_hide_all" -> value as? Boolean
            "pref_island_outline_width_tenths" -> (value as? Number)?.toLong()?.coerceIn(5L, 20L)
            "pref_island_outline_alpha" -> (value as? Number)?.toLong()?.coerceIn(10L, 100L)
            "pref_island_outline_style" -> (value as? String)?.takeIf { it in VALID_OUTLINE_STYLES }
            "pref_default_app_island_strategy" -> (value as? String)?.takeIf { it in VALID_DEFAULT_APP_STRATEGIES }
            "pref_hotspot_icon_color", "pref_cat_den_outer_glow_color" ->
                (value as? String)?.trim()?.takeIf { it.isEmpty() || HEX_COLOR_REGEX.matches(it) }
            IslandBehaviorConfig.STYLE_KEY -> (value as? String)?.let(IslandBehaviorConfig::style)
            IslandBehaviorConfig.COLOR_KEY -> (value as? String)?.let(IslandBehaviorConfig::color)
            IslandBehaviorConfig.INDICATOR_GAP_KEY -> (value as? Number)?.toLong()
                ?.let(IslandBehaviorConfig::indicatorGap)
            IslandBehaviorConfig.INDICATOR_ANGLE_KEY -> (value as? Number)?.toLong()
                ?.let(IslandBehaviorConfig::indicatorAngle)
            IslandBehaviorConfig.INDICATOR_WIDTH_KEY -> (value as? Number)?.toLong()
                ?.let(IslandBehaviorConfig::indicatorWidth)
            IslandBehaviorConfig.BALANCE_AUTO_FILL_KEY -> value as? Boolean
            "pref_cat_den_fixed_width" -> (value as? Number)?.toLong()
                ?.let { IslandWidthPreferences.clamp(it).toLong() }
            else -> when (value) {
                is Double -> value.takeIf { it.isFinite() }
                is Float -> value.takeIf { it.isFinite() }
                else -> value
            }
        }
    }
}
