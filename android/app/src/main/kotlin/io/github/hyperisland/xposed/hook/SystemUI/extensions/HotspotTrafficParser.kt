package io.github.hyperisland.xposed.hook.SystemUI.extensions

import java.util.Locale

/**
 * Pure-JVM parser and formatter for SoftAP / Wi-Fi hotspot interface traffic
 * read from `/proc/net/dev`.
 */
internal object HotspotTrafficParser {
    const val MIN_SPEED_SAMPLE_INTERVAL_MS = 500L

    val PREFERRED_INTERFACES = listOf(
        "ap0",
        "swlan0",
        "wlan2",
        "wlan1",
        "softap0",
        "ap_br_wlan2",
        "ap_br_wlan1",
        "ap_br_wlan0",
    )

    private val EXACT_INTERFACE_SET = PREFERRED_INTERFACES.toSet()
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun isHotspotInterface(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return trimmed in EXACT_INTERFACE_SET ||
            trimmed.startsWith("ap_br_wlan") ||
            trimmed.startsWith("softap")
    }

    /**
     * Parses `/proc/net/dev` content and returns the combined `(rx + tx)` byte count
     * for the active hotspot interface, or `null` when no hotspot interface is present
     * or the input cannot be parsed.
     */
    fun parseHotspotTotalBytes(procNetDevContent: String): Long? {
        if (procNetDevContent.isBlank()) return null
        return parseHotspotTotalBytes(procNetDevContent.lineSequence())
    }

    fun parseHotspotTotalBytes(lines: Sequence<String>): Long? {
        val parsed = LinkedHashMap<String, Long>()
        lines.forEach { rawLine ->
            val colonIdx = rawLine.indexOf(':')
            if (colonIdx <= 0) return@forEach
            val iface = rawLine.substring(0, colonIdx).trim()
            if (!isHotspotInterface(iface)) return@forEach
            val stats = rawLine.substring(colonIdx + 1).trim()
            if (stats.isEmpty()) return@forEach
            val cols = stats.split(WHITESPACE_REGEX)
            if (cols.size <= 8) return@forEach
            val rx = cols[0].toLongOrNull() ?: return@forEach
            val tx = cols[8].toLongOrNull() ?: return@forEach
            if (rx < 0L || tx < 0L) return@forEach
            parsed[iface] = rx + tx
        }
        if (parsed.isEmpty()) return null

        // Prefer the first known interface with active (>0) traffic, then any known interface,
        // then any other matched hotspot interface (e.g. dynamic ap_br_wlan* / softap*).
        for (preferred in PREFERRED_INTERFACES) {
            val total = parsed[preferred]
            if (total != null && total > 0L) return total
        }
        parsed.values.firstOrNull { it > 0L }?.let { return it }
        for (preferred in PREFERRED_INTERFACES) {
            parsed[preferred]?.let { return it }
        }
        return parsed.values.firstOrNull()
    }

    fun computeSpeedBps(
        deltaBytes: Long,
        elapsedMs: Long,
        previousSpeedBps: Long?,
    ): Long {
        if (elapsedMs < MIN_SPEED_SAMPLE_INTERVAL_MS) {
            return previousSpeedBps?.coerceAtLeast(0L) ?: 0L
        }
        return (deltaBytes.coerceAtLeast(0L) * 1000L) / elapsedMs
    }

    fun buildSignature(
        hotspotActive: Boolean,
        leftMode: String,
        rightMode: String,
        leftText: String,
        rightText: String,
        iconColor: String,
        showWhenEmpty: Boolean,
    ): String = "$hotspotActive|$leftMode|$rightMode|$leftText|$rightText|$iconColor|$showWhenEmpty"

    fun formatSpeed(bps: Long?): String {
        if (bps == null || bps < 0L) return "--"
        return when {
            bps >= 1024L * 1024L -> String.format(Locale.US, "%.1fMB/s", bps / (1024.0 * 1024.0))
            bps >= 1024L -> "${bps / 1024L}KB/s"
            else -> "${bps}B/s"
        }
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "--"
        return when {
            bytes >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L ->
                String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> "${bytes / 1024L}KB"
            else -> "${bytes}B"
        }
    }
}

/**
 * Pure-JVM tracker for `WifiManager.SoftApCallback.onConnectedClientsChanged` overloads.
 *
 * On Android 12+ dual-band/bridged SoftAP, the framework may invoke both the 1-arg aggregate
 * `onConnectedClientsChanged(List<WifiClient>)` (total across all bands) and the 2-arg per-instance
 * `onConnectedClientsChanged(SoftApInfo, List<WifiClient>)` (single band). Keeping both streams
 * separate ensures per-band callbacks never clobber the authoritative aggregate count, while
 * ROMs that only dispatch the 2-arg overload still report the accurate sum across active bands.
 */
internal class HotspotClientCountTracker {
    private var totalFromAggregate: Int = -1
    private val perInstanceCounts = LinkedHashMap<String, Int>()

    @Synchronized
    fun onAggregateClients(count: Int) {
        totalFromAggregate = count.coerceAtLeast(0)
    }

    @Synchronized
    fun onInstanceClients(instanceKey: String, count: Int) {
        perInstanceCounts[instanceKey] = count.coerceAtLeast(0)
    }

    @Synchronized
    fun onInstanceRemoved(instanceKey: String) {
        perInstanceCounts.remove(instanceKey)
    }

    @Synchronized
    fun currentCount(): Int {
        if (totalFromAggregate >= 0) return totalFromAggregate
        if (perInstanceCounts.isNotEmpty()) return perInstanceCounts.values.sum()
        return -1
    }

    @Synchronized
    fun reset() {
        totalFromAggregate = -1
        perInstanceCounts.clear()
    }
}

/**
 * Pure-JVM polling gate so HotspotIsland stops background timers and `/proc/net/dev` reads
 * completely while the screen is off, resuming immediately on `ACTION_SCREEN_ON`.
 */
internal object HotspotPollingPolicy {
    fun shouldPoll(
        featureEnabled: Boolean,
        hotspotActive: Boolean,
        screenInteractive: Boolean,
    ): Boolean = featureEnabled && hotspotActive && screenInteractive
}
