package io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass

/**
 * Coordinates HyperOS 4 PassWindowBlur sampler retention between SoftGlass and
 * Os4LiquidGlassBackdrop so SystemUI transition settle callbacks do not close the
 * backdrop sampler while either renderer owns an active island surface.
 */
internal object PassWindowBlurKeepAlivePolicy {
    const val BACKDROP_HANDOFF_TIMEOUT_MS = 1500L

    fun shouldKeepPassBlur(
        requested: Boolean,
        hasSoftGlassRendering: Boolean,
        hasLiquidBackdropActive: Boolean,
    ): Boolean = !requested && (hasSoftGlassRendering || hasLiquidBackdropActive)

    fun shouldReleaseRetainedPassBlur(
        hasSoftGlassRendering: Boolean,
        hasLiquidBackdropActive: Boolean,
        isSystemOwned: Boolean,
    ): Boolean = !hasSoftGlassRendering && !hasLiquidBackdropActive && !isSystemOwned
}
