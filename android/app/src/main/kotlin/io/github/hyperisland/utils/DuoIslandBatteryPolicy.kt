package io.github.hyperisland.utils

/**
 * Pure-JVM policy for Duo Island mode (left: time, right: status/battery ring with contrast adaptation
 * and red ring alert below 10% battery).
 */
internal object DuoIslandBatteryPolicy {
    const val PREF_DUO_ISLAND_ENABLED = "pref_keep_island_duo_mode"
    const val PREF_ISLAND_TEXT_COLOR_MODE = "pref_island_text_color_mode"
    const val TEXT_COLOR_DEFAULT = "default"
    const val TEXT_COLOR_WHITE = "white"
    const val TEXT_COLOR_BLACK = "black"
    const val TEXT_COLOR_FOLLOW_BACKGROUND = "follow_background"
    const val TEXT_COLOR_INVERT_BACKGROUND = "invert_background"
    const val TEXT_COLOR_FOLLOW_STATUS_BAR = "follow_status_bar"
    const val TEXT_COLOR_INVERT_STATUS_BAR = "invert_status_bar"
    const val LOW_BATTERY_THRESHOLD = 10

    const val COLOR_LOW_BATTERY_RED = 0xFFFF3B30.toInt()
    const val COLOR_CHARGING_GREEN = 0xFF34C759.toInt()
    const val COLOR_ON_DARK = 0xFFFFFFFF.toInt()
    const val COLOR_ON_LIGHT = 0xFF1C1C1E.toInt()

    fun isLowBattery(level: Int): Boolean = level in 0 until LOW_BATTERY_THRESHOLD

    fun usesStatusBarTintAdaptation(
        hasCustomSurface: Boolean,
        islandTextColorMode: String,
    ): Boolean = hasCustomSurface &&
        (islandTextColorMode == TEXT_COLOR_FOLLOW_STATUS_BAR ||
            islandTextColorMode == TEXT_COLOR_INVERT_STATUS_BAR)

    fun usesBackgroundAdaptation(
        hasCustomSurface: Boolean,
        islandTextColorMode: String,
    ): Boolean = hasCustomSurface &&
        (islandTextColorMode == TEXT_COLOR_FOLLOW_BACKGROUND ||
            islandTextColorMode == TEXT_COLOR_INVERT_BACKGROUND)

    /**
     * Resolves whether the Duo battery ring sits on a dark island surface.
     *
     * Default stock islands are pure black regardless of the foreground app's status bar tint,
     * so they must always stay `darkBg = true`. Only when a custom background/glass material
     * is active AND light-surface text/tint/background adaptation is configured may the ring
     * switch to dark.
     */
    fun resolveDarkBackground(
        hasCustomSurface: Boolean,
        islandTextColorMode: String,
        statusBarTintIsLight: Boolean?,
        regionDark: Boolean? = null,
    ): Boolean {
        if (!hasCustomSurface) return true
        return when (islandTextColorMode) {
            TEXT_COLOR_BLACK -> false
            TEXT_COLOR_FOLLOW_BACKGROUND -> regionDark ?: statusBarTintIsLight ?: true
            TEXT_COLOR_INVERT_BACKGROUND -> (regionDark ?: statusBarTintIsLight)?.not() ?: true
            TEXT_COLOR_FOLLOW_STATUS_BAR -> statusBarTintIsLight ?: true
            TEXT_COLOR_INVERT_STATUS_BAR -> statusBarTintIsLight?.not() ?: true
            else -> true
        }
    }

    fun ringColor(level: Int, isCharging: Boolean, darkBackground: Boolean): Int = when {
        isLowBattery(level) -> COLOR_LOW_BATTERY_RED
        isCharging -> COLOR_CHARGING_GREEN
        darkBackground -> COLOR_ON_DARK
        else -> COLOR_ON_LIGHT
    }

    fun ringTrackColor(darkBackground: Boolean): Int =
        if (darkBackground) 0x4DFFFFFF else 0x33000000

    fun ringSweepAngle(level: Int): Float =
        (level.coerceIn(0, 100) / 100f) * 360f

    fun formatTime(hour24: Int, minute: Int): String =
        "%02d:%02d".format(hour24.coerceIn(0, 23), minute.coerceIn(0, 59))
}

internal data class DuoRingCacheKey(
    val level: Int,
    val ringColor: Int,
    val trackColor: Int,
)

/** Pure-JVM single-entry cache for Duo battery ring Icon/Bitmap keyed by (level, ringColor, trackColor). */
internal class DuoBatteryRingCache<T : Any> {
    @Volatile private var cachedKey: DuoRingCacheKey? = null
    @Volatile private var cachedValue: T? = null

    @Synchronized
    fun getOrCreate(level: Int, ringColor: Int, trackColor: Int, factory: () -> T): T {
        val key = DuoRingCacheKey(level, ringColor, trackColor)
        val current = cachedValue
        if (current != null && cachedKey == key) return current
        val created = factory()
        cachedKey = key
        cachedValue = created
        return created
    }

    @Synchronized
    fun clear() {
        cachedKey = null
        cachedValue = null
    }
}
