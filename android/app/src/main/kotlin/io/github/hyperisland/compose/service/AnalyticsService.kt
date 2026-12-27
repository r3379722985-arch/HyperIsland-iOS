package io.github.hyperisland.compose.service

import android.content.Context

/**
 * Community fork removes all third-party telemetry and analytics uploads.
 * Kept as a binary/source-compatible no-op for existing startup call sites.
 */
internal object AnalyticsService {
    @Suppress("UNUSED_PARAMETER")
    fun trackEnvironmentSnapshot(context: Context, isNewUser: Boolean) = Unit
}
