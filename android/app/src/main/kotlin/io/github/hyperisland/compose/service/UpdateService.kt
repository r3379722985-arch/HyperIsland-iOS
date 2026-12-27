package io.github.hyperisland.compose.service

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class AppUpdate(
    val version: String,
    val releaseUrl: String,
    val changelog: String,
)

internal object UpdateService {
    private val IOS_MOD_VERSION_REGEX = Regex("""^(\d+)\.(\d+)\.(\d+)-ios\.(\d+)$""")

    fun isForkBuild(version: String): Boolean = version.contains('-')

    fun isIosModBuild(version: String): Boolean =
        IOS_MOD_VERSION_REGEX.matches(version.trim().removePrefix("v"))

    fun supportsOnlineUpdateCheck(version: String): Boolean =
        !isForkBuild(version) || isIosModBuild(version)

    suspend fun fetchIfNewer(currentVersion: String): AppUpdate? = withContext(Dispatchers.IO) {
        if (!supportsOnlineUpdateCheck(currentVersion)) return@withContext null
        val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = NETWORK_TIMEOUT_MILLIS
            readTimeout = NETWORK_TIMEOUT_MILLIS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "HyperIsland-iOS/$currentVersion")
        }
        try {
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub release request failed with HTTP $responseCode")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(body)
            val remoteVersion = release.optString("tag_name").removePrefix("v")
            if (remoteVersion.isBlank() || !isNewer(remoteVersion, currentVersion)) {
                return@withContext null
            }
            val releaseHtmlUrl = release.optString("html_url")
                .takeIf { it.startsWith("https://github.com/") }
                ?: MODULE_DOWNLOAD_URL
            AppUpdate(
                version = remoteVersion,
                releaseUrl = releaseHtmlUrl,
                changelog = release.optString("body"),
            )
        } finally {
            connection.disconnect()
        }
    }

    fun isNewer(remote: String, current: String): Boolean {
        val remoteParts = versionParts(remote)
        val currentParts = versionParts(current)
        for (index in 0 until VERSION_PART_COUNT) {
            if (remoteParts[index] > currentParts[index]) return true
            if (remoteParts[index] < currentParts[index]) return false
        }
        val remoteIosRev = iosRevisionOrNull(remote)
        val currentIosRev = iosRevisionOrNull(current)
        return when {
            remoteIosRev != null && currentIosRev != null -> remoteIosRev > currentIosRev
            remoteIosRev != null && currentIosRev == null -> true
            else -> false
        }
    }

    private fun iosRevisionOrNull(version: String): Int? =
        IOS_MOD_VERSION_REGEX.matchEntire(version.trim().removePrefix("v"))
            ?.groupValues
            ?.getOrNull(4)
            ?.toIntOrNull()

    private fun versionParts(version: String): List<Int> = version
        .trim()
        .removePrefix("v")
        .split('.')
        .take(VERSION_PART_COUNT)
        .map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        .let { parts -> List(VERSION_PART_COUNT) { index -> parts.getOrElse(index) { 0 } } }
}

private const val LATEST_RELEASE_API =
    "https://api.github.com/repos/r3379722985-arch/HyperIsland-iOS/releases/latest"
private const val MODULE_DOWNLOAD_URL =
    "https://github.com/r3379722985-arch/HyperIsland-iOS/releases/latest"
private const val NETWORK_TIMEOUT_MILLIS = 10_000
private const val VERSION_PART_COUNT = 3
