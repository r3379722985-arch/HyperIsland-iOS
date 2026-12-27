package io.github.hyperisland.compose.service

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.hyperisland.BuildConfig
import io.github.hyperisland.XposedPrefsSyncApp
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.IslandMaterialConfig
import io.github.hyperisland.utils.DevelopmentEnvironmentInfoProvider
import io.github.hyperisland.utils.HyperOsVersionUtil
import io.github.hyperisland.utils.SystemPropertyReader
import java.security.MessageDigest
import kotlin.math.pow

/**
 * 诊断自检（只读）：汇总排障时最常被问到的状态，生成可一键复制的纯文本。
 *
 * 只读原则：不写配置、不请求权限、不触发 Root、不做任何自动修复。
 * ConfigManager 运行在 SystemUI 进程、其 initialized 标志是进程内私有状态，
 * 设置进程读不到，这里只能用应用侧的代理信号（LSPosed 服务连接、作用域、
 * RemotePreferences 是否可打开）间接判断，并在报告里明说这一点，
 * 不把代理信号冒充 ConfigManager 本身的状态。
 */
internal data class DiagnosticsSection(
    val title: String,
    val lines: List<String>,
)

internal data class DiagnosticsReport(
    val sections: List<DiagnosticsSection>,
) {
    fun toPlainText(): String = buildString {
        appendLine("HyperIsland 诊断自检（只读）")
        sections.forEach { section ->
            appendLine()
            appendLine("[${section.title}]")
            section.lines.forEach { appendLine(it) }
        }
    }.trimEnd()
}

internal object DiagnosticsService {

    private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private const val APP_LIST_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"
    private const val SEND_ISLAND_PERMISSION = "io.github.hyperisland.SEND_ISLAND"

    fun collect(context: Context, prefs: FlutterPrefsRepository): DiagnosticsReport {
        val appContext = context.applicationContext
        return DiagnosticsReport(
            listOf(
                appSection(appContext),
                deviceSection(appContext),
                moduleSection(appContext),
                configSection(appContext, prefs),
                permissionSection(appContext),
                glassSection(appContext, prefs),
            ),
        )
    }

    private fun appSection(context: Context): DiagnosticsSection {
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return DiagnosticsSection(
            title = "应用",
            lines = listOf(
                "版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                "构建时间: ${BuildConfig.BUILD_TIME}",
                "签名类型: ${if (debuggable) "debug（可调试）" else "release"}",
                "签名证书 SHA-256（前 16 位）: ${signingCertPrefix(context)}",
            ),
        )
    }

    private fun deviceSection(context: Context): DiagnosticsSection {
        val hyperOsName = SystemPropertyReader.get("ro.mi.os.version.name").ifBlank { "unknown" }
        val hyperOsMajor = HyperOsVersionUtil.getMajorVersion()
        val systemUi = DevelopmentEnvironmentInfoProvider.packageVersion(context, SYSTEM_UI_PACKAGE)
        val focusProtocol = Settings.System.getInt(
            context.contentResolver,
            "notification_focus_protocol",
            0,
        )
        return DiagnosticsSection(
            title = "设备 / 系统",
            lines = listOf(
                "设备: ${deviceModel()}",
                "Android: ${Build.VERSION.RELEASE.orEmpty().ifBlank { "unknown" }} (API ${Build.VERSION.SDK_INT})",
                "HyperOS: $hyperOsName（主版本识别: ${if (hyperOsMajor == 0) "未识别" else hyperOsMajor.toString()}）",
                "ROM 版本: ${SystemPropertyReader.get("ro.build.version.incremental").ifBlank { "unknown" }}",
                "SystemUI: ${systemUi.versionName} (${systemUi.versionCode})",
                "焦点通知协议: $focusProtocol",
            ),
        )
    }

    private fun moduleSection(context: Context): DiagnosticsSection {
        val serviceReady = XposedPrefsSyncApp.isReady()
        val frameworkInfo = if (serviceReady) {
            runCatching {
                (context.applicationContext as XposedPrefsSyncApp).getFrameworkInfo()
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val scope = (frameworkInfo["scope"] as? List<*>)
            ?.filterIsInstance<String>()
            .orEmpty()
        val remotePrefsAvailable = frameworkInfo["remotePrefsAvailable"] as? Boolean
        val moduleActive = DevelopmentEnvironmentInfoProvider.isModuleActive(context)
        return DiagnosticsSection(
            title = "LSPosed / 模块",
            lines = listOf(
                "模块激活（框架版本受支持且含 SystemUI 作用域）: ${yesNo(moduleActive)}",
                "LSPosed 服务已连接: ${yesNo(serviceReady)}",
                "框架: ${frameworkInfo["frameworkName"]?.toString().orEmpty().ifBlank { "unknown" }} " +
                    "${frameworkInfo["frameworkVersion"]?.toString().orEmpty().ifBlank { "" }}".trimEnd(),
                "框架 API 版本: ${(frameworkInfo["apiVersion"] as? Number)?.toInt()?.takeIf { it > 0 } ?: "unknown"}",
                "作用域: ${if (scope.isEmpty()) "（空或未连接）" else scope.joinToString(", ")}",
                "含 SystemUI 作用域: ${yesNo(SYSTEM_UI_PACKAGE in scope)}",
                "RemotePreferences 可打开: ${remotePrefsAvailable?.let(::yesNo) ?: "unknown（服务未连接）"}",
            ),
        )
    }

    private fun configSection(context: Context, prefs: FlutterPrefsRepository): DiagnosticsSection {
        val schemaVersion = prefs.getLong("pref_config_schema_version", 0L)
        val remotePrefsAvailable = if (XposedPrefsSyncApp.isReady()) {
            runCatching {
                (context.applicationContext as XposedPrefsSyncApp)
                    .getFrameworkInfo()["remotePrefsAvailable"] as? Boolean
            }.getOrNull()
        } else {
            null
        }
        return DiagnosticsSection(
            title = "配置",
            lines = listOf(
                "配置 schema 版本: ${if (schemaVersion > 0) schemaVersion.toString() else "未记录"}",
                "ConfigManager: 运行在 SystemUI 进程，设置进程无法直接读取其初始化状态",
                "应用侧代理信号（RemotePreferences 可打开）: " +
                    (remotePrefsAvailable?.let(::yesNo) ?: "unknown（服务未连接）"),
            ),
        )
    }

    private fun permissionSection(context: Context): DiagnosticsSection {
        val notificationsEnabled = runCatching {
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()
        }.getOrNull()
        return DiagnosticsSection(
            title = "关键权限",
            lines = listOf(
                "通知开关（系统设置）: ${notificationsEnabled?.let(::yesNo) ?: "unknown"}",
                "应用列表权限 GET_INSTALLED_APPS: ${granted(context, APP_LIST_PERMISSION)}",
                "蓝牙连接 BLUETOOTH_CONNECT: ${granted(context, "android.permission.BLUETOOTH_CONNECT")}",
                "蓝牙扫描 BLUETOOTH_SCAN: ${granted(context, "android.permission.BLUETOOTH_SCAN")}",
                "超级岛广播 SEND_ISLAND（signature）: ${granted(context, SEND_ISLAND_PERMISSION)}",
            ),
        )
    }

    private fun glassSection(context: Context, prefs: FlutterPrefsRepository): DiagnosticsSection {
        val settings = runCatching { IslandMaterialService(prefs, context).load() }.getOrNull()
            ?: return DiagnosticsSection("岛材质 / 玻璃参数", listOf("读取失败"))
        val lines = mutableListOf<String>()
        lines += "小岛跟随大岛: ${yesNo(settings.smallFollowBig)}；展开跟随大岛: ${yesNo(settings.expandFollowBig)}"
        lines += materialLine("大岛", settings.big)
        lines += materialLine("小岛（生效）", settings.effective(io.github.hyperisland.compose.data.IslandMaterialState.Small))
        lines += materialLine("展开（生效）", settings.effective(io.github.hyperisland.compose.data.IslandMaterialState.Expand))
        lines += contrastLines(settings.big)
        return DiagnosticsSection("岛材质 / 玻璃参数", lines)
    }

    private fun materialLine(label: String, config: IslandMaterialConfig): String =
        "$label: type=${config.type.value} blend=${config.blendColor}@${config.blendOpacity}% " +
            "blur=${config.blur} softDarker=${config.softDarker} darker=${config.darker}"

    /**
     * 白底最坏情况下的对比度估算：只算 tint 以 blendOpacity 叠在纯白背景上，
     * 不计模糊、不计 softDarker（它缩放的是原生参数、原值未知，不能计入对比度）。
     */
    private fun contrastLines(config: IslandMaterialConfig): List<String> {
        val estimate = GlassContrastEstimate.whiteTextOnWhiteBackground(
            blendColorHex = config.blendColor,
            blendOpacityPercent = config.blendOpacity,
        ) ?: return listOf("白底白字对比度估算: 混合色无法解析（${config.blendColor}）")
        return listOf(
            "白底白字对比度估算（仅 tint，不计模糊/softDarker）: 主标题 ${formatRatio(estimate.titleRatio)}:1",
            "副标题 85% 不透明度: ${formatRatio(estimate.subtitleRatio(0.85))}:1；" +
                "90%: ${formatRatio(estimate.subtitleRatio(0.90))}:1",
        )
    }

    private fun formatRatio(ratio: Double): String =
        String.format(java.util.Locale.US, "%.2f", ratio)

    private fun deviceModel(): String =
        SystemPropertyReader.get("ro.product.marketname")
            .ifBlank { Build.MODEL.orEmpty().trim() }
            .ifBlank { "unknown" }

    private fun signingCertPrefix(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        )
        val signer = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return "unknown"
        val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
        digest.joinToString("") { "%02x".format(it) }.take(16)
    }.getOrDefault("unknown")

    private fun granted(context: Context, permission: String): String =
        if (ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            "已授予"
        } else {
            "未授予"
        }

    private fun yesNo(value: Boolean): String = if (value) "是" else "否"
}

/**
 * 玻璃 tint 对比度的纯函数估算（WCAG 相对亮度）。
 *
 * 模型：背景取纯白（最坏情况），tint 色以 blendOpacity 做 alpha 合成得到岛底色，
 * 文字为白色；副标题再按其不透明度与岛底色合成。模糊不改变平均亮度、
 * softDarker 缩放的原生参数原值未知，两者都不计入——估算因此偏保守。
 */
internal class GlassContrastEstimate private constructor(
    private val background: DoubleArray,
) {
    val titleRatio: Double = contrastRatio(WHITE, background)

    fun subtitleRatio(opacity: Double): Double {
        val alpha = opacity.coerceIn(0.0, 1.0)
        val foreground = DoubleArray(3) { index -> 255.0 * alpha + background[index] * (1.0 - alpha) }
        return contrastRatio(foreground, background)
    }

    companion object {
        private val WHITE = doubleArrayOf(255.0, 255.0, 255.0)

        /** blendColorHex 形如 #RRGGBB / #AARRGGBB；解析失败返回 null。 */
        fun whiteTextOnWhiteBackground(
            blendColorHex: String,
            blendOpacityPercent: Int,
        ): GlassContrastEstimate? {
            val rgb = parseHexColor(blendColorHex) ?: return null
            val alpha = blendOpacityPercent.coerceIn(0, 100) / 100.0
            val background = DoubleArray(3) { index ->
                rgb[index] * alpha + 255.0 * (1.0 - alpha)
            }
            return GlassContrastEstimate(background)
        }

        internal fun parseHexColor(hex: String): DoubleArray? {
            val cleaned = hex.trim().removePrefix("#")
            val rgb = when (cleaned.length) {
                6 -> cleaned
                8 -> cleaned.substring(2)
                else -> return null
            }
            val value = rgb.toLongOrNull(16) ?: return null
            return doubleArrayOf(
                ((value shr 16) and 0xFF).toDouble(),
                ((value shr 8) and 0xFF).toDouble(),
                (value and 0xFF).toDouble(),
            )
        }

        private fun contrastRatio(first: DoubleArray, second: DoubleArray): Double {
            val firstLuminance = relativeLuminance(first)
            val secondLuminance = relativeLuminance(second)
            val lighter = maxOf(firstLuminance, secondLuminance)
            val darker = minOf(firstLuminance, secondLuminance)
            return (lighter + 0.05) / (darker + 0.05)
        }

        private fun relativeLuminance(rgb: DoubleArray): Double {
            fun linearize(channel: Double): Double {
                val srgb = channel / 255.0
                return if (srgb <= 0.03928) srgb / 12.92
                else ((srgb + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linearize(rgb[0]) +
                0.7152 * linearize(rgb[1]) +
                0.0722 * linearize(rgb[2])
        }
    }
}
