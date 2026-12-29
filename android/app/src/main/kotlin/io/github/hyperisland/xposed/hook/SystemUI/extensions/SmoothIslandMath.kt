package io.github.hyperisland.xposed.hook.SystemUI.extensions

import kotlin.math.min

/**
 * Pure-JVM curvature & transition-blending math for SmoothIslandHook.
 *
 * Keeps `androidx.graphics.shapes.CornerRounding` smoothing strictly within `0f..1f`
 * while allowing a wider user-facing curvature strength (`0f..1.5f`) and smooth
 * blending during non-capsule morphing (small <-> big <-> expand) to avoid abrupt kinks.
 */
internal object SmoothIslandMath {
    const val MIN_SMOOTHING = 0.0f
    const val MAX_SMOOTHING = 1.5f
    const val DEFAULT_SMOOTHING = 0.8f
    const val CAPSULE_RADIUS_TOLERANCE = 1.5f
    const val OS4_MAX_CAPSULE_HEIGHT_DP = 72f
    private const val TRANSITION_MIN_RADIUS_RATIO = 0.35f

    /**
     * 澎湃 OS4 展开大卡片挂有原生 PassBlur 与阴影层：对其调用 `outline.setPath()` 并关闭
     * `setSmoothCornerEnabled` 会让 HWUI 退化为矩形外接框裁切，在卡片四角露出白色直角方框。
     * 展开态保留 OS4 原生硬件平滑圆角（RoundRect Outline）可同时维持平滑曲率与无白边阴影。
     */
    fun shouldPreserveOs4RoundRectOutline(
        os4OfficialSmoothMode: Boolean,
        isExpandedTarget: Boolean,
        heightDp: Float,
    ): Boolean = os4OfficialSmoothMode && (isExpandedTarget || heightDp > OS4_MAX_CAPSULE_HEIGHT_DP)

    data class EffectiveCorner(
        val radius: Float,
        val smoothing: Float,
    )

    fun clampSmoothing(value: Float): Float = value.coerceIn(MIN_SMOOTHING, MAX_SMOOTHING)

    /**
     * Computes effective `(radius, smoothing)` for `RoundedPolygon.rectangle`, or `null`
     * when the outline should keep stock geometry (flat/near-rectangular or smoothing == 0).
     */
    fun computeEffectiveCorner(
        width: Float,
        height: Float,
        rawRadius: Float,
        userSmoothing: Float,
    ): EffectiveCorner? {
        if (width <= 0f || height <= 0f || rawRadius <= 0f) return null
        val clamped = clampSmoothing(userSmoothing)
        if (clamped <= 0f) return null

        val minHalf = min(width, height) * 0.5f
        val capsuleThreshold = minHalf - CAPSULE_RADIUS_TOLERANCE
        val transitionFloor = minHalf * TRANSITION_MIN_RADIUS_RATIO
        if (rawRadius < transitionFloor) return null

        // Smoothstep ramp across transitional radii so small <-> big <-> expand morphing
        // never snaps abruptly when crossing the capsule threshold.
        val edgeBlend = if (rawRadius >= capsuleThreshold || capsuleThreshold <= transitionFloor) {
            1f
        } else {
            val t = ((rawRadius - transitionFloor) / (capsuleThreshold - transitionFloor))
                .coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }

        // CornerRounding enforces smoothing in 0f..1f. Values in (1.0f..1.5f] keep smoothing
        // at 1.0f and gently bias transitional radii toward full pill curvature.
        val effectiveSmoothing = (min(1f, clamped) * edgeBlend).coerceIn(0f, 1f)
        if (effectiveSmoothing <= 0.001f) return null

        val extraCurvature = (clamped - 1f).coerceAtLeast(0f) // 0f..0.5f
        val boostedRadius = if (extraCurvature > 0f) {
            val target = minHalf
            rawRadius + (target - rawRadius) * (extraCurvature * 0.4f) * edgeBlend
        } else {
            rawRadius
        }
        val safeRadius = boostedRadius.coerceIn(0f, minHalf)
        return EffectiveCorner(radius = safeRadius, smoothing = effectiveSmoothing)
    }
}
