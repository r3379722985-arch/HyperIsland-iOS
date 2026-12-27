package io.github.hyperisland.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL

/**
 * 预设 / 备份 / 云端配置的统一安全校验（纯 JVM，可单测）。
 *
 * 白名单策略（仓库约 369 个 `pref_` 键，含动态后缀，不写死全集）：
 * - 分节层：预设写入必须落在 ConfigSectionRegistry 的分节 exact+prefix 范围内；
 *   备份导入必须命中任一分节、动态家族或 [EXTRA_KNOWN_KEYS]。
 * - 动态家族：`pref_app_config_<包名>`、旧版 toast/notification/channel 字段前缀+包名、
 *   `pref_channels_<包名>`，包名段必须合法，防 `../`、空格、大小写别名绕过。
 * - 键语法统一 `^pref_[a-z0-9_]+$`（动态家族的包名段除外）：大小写变体、空格、
 *   `flutter.` 前缀别名一律拒绝，不做 trim/lowercase 归一化（归一化反而制造别名）。
 * - 私密键与服务端点键永不接受预设/备份写入、永不导出：换端点等于把现有凭据
 *   发往预设/备份作者的服务器。
 * 新增配置键时登记到分节注册表即可被白名单覆盖；新动态家族需在此补家族规则。
 */
internal object ConfigGuard {
    /** 备份 / 云端响应 / 剪贴板预设的统一上限：2MB（字节）。 */
    const val MAX_PAYLOAD_BYTES = 2_000_000
    const val MAX_STRING_CHARS = 32_768
    const val MAX_APP_CONFIG_CHARS = 262_144
    private const val MAX_FIELD_STRING_CHARS = 4_096
    private const val MAX_JSON_DEPTH = 32
    private const val MAX_JSON_NODES = 100_000

    /** 数值上限：覆盖 ARGB uint32， 超出的一律视为恶意/损坏（防 SystemUI 侧溢出崩溃）。 */
    private const val MAX_NUMBER_ABS = 4_294_967_295.0

    /** 服务端点键：与私密键同级，预设/备份不写、导出不带。 */
    val endpointKeys = setOf("pref_ai_url", "pref_home_assistant_url")

    /** 永不进预设/备份的键（私密 + 端点）。 */
    val blockedKeys: Set<String> = ConfigStorageSchema.privateKeys + endpointKeys

    /** 仅本机有效的键（宠物领养状态），不导入不导出。 */
    val localOnlyKeys = setOf("pref_cat_den_adopted", "pref_cat_den_model_id")

    /**
     * 不属于任何预设分节、但备份应保留的已知键（核对 369 键全集后，分节与
     * 动态家族之外的剩余项）。新键优先登记分节，不要往这里堆。
     */
    val extraKnownKeys = setOf(
        "pref_check_update_on_launch",
        "pref_config_app_version",
        "pref_config_schema_version",
        "pref_debug_disabled_hooks",
        "pref_debug_log",
        "pref_debug_mode",
        "pref_generic_whitelist",
        "pref_hide_desktop_icon",
        "pref_keep_island",
        "pref_locale",
        "pref_monet_color_enabled",
        "pref_onboarding_completed",
        "pref_predictive_back_max_translation",
        "pref_scene_fullscreen",
        "pref_scene_landscape",
        "pref_show_welcome",
        "pref_theme_mode",
        "pref_theme_seed_color",
        "pref_channel_island_outer_glow",
        "pref_channel_outer_glow",
    )

    private val KEY_REGEX = Regex("^pref_[a-z0-9_]+$")
    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$")
    private const val APP_CONFIG_PREFIX = "pref_app_config_"
    private const val CHANNELS_PREFIX = "pref_channels_"

    /** 旧版动态字段前缀（toast/notification/channel），后缀为包名（channel 再加 _渠道id）。 */
    private val legacyPrefixes: List<String> by lazy {
        (ConfigStorageSchema.toastFields.values +
            ConfigStorageSchema.notificationFields.values +
            ConfigStorageSchema.channelFields.values).map { it.prefix }.distinct()
    }

    fun isBlockedKey(key: String): Boolean = key in blockedKeys || key in localOnlyKeys

    fun isValidPackageName(name: String): Boolean =
        name.length in 1..255 && PACKAGE_REGEX.matches(name)

    /** 普通键语法；动态家族键单独走 [isDynamicFamilyKey]。 */
    fun isValidKeySyntax(key: String): Boolean = key.length <= 128 && KEY_REGEX.matches(key)

    fun isAppConfigKey(key: String): Boolean =
        key.startsWith(APP_CONFIG_PREFIX) && isValidPackageName(key.removePrefix(APP_CONFIG_PREFIX))

    /**
     * 动态家族键：app_config / channels / 旧版字段前缀 + 合法包名段。
     * channel 字段形如 `pref_channel_template_<包名>_<渠道id>`，渠道 id 可含任意
     * 非空白字符，这里只要求包名段可切分（取最长合法包名前缀由迁移逻辑处理），
     * 校验层要求后缀非空、无空格/控制字符、长度受限。
     */
    fun isDynamicFamilyKey(key: String): Boolean {
        if (isAppConfigKey(key)) return true
        if (key.startsWith(CHANNELS_PREFIX)) {
            return isValidPackageName(key.removePrefix(CHANNELS_PREFIX))
        }
        val prefix = legacyPrefixes.firstOrNull { key.startsWith(it) } ?: return false
        val suffix = key.removePrefix(prefix)
        if (suffix.isEmpty() || suffix.length > 512) return false
        if (suffix.any { it.isWhitespace() || it.isISOControl() }) return false
        // toast/notification 后缀就是包名；channel 后缀是 包名_渠道id，包名段须合法。
        val isChannel = ConfigStorageSchema.channelFields.values.any { it.prefix == prefix }
        return if (isChannel) {
            val pkg = suffix.substringBefore('_')
            // 包名本身含点，渠道分隔符是包名后的下划线；无法确切切分时要求首段合法即可，
            // 真正的切分由迁移逻辑按已装包名最长匹配完成，校验层只挡注入形态。
            isValidPackageName(pkg) || isValidPackageName(suffix)
        } else {
            isValidPackageName(suffix)
        }
    }

    /**
     * 备份导入/导出的键白名单。[sectionMatcher] 为分节注册表的并集匹配
     * （exact+prefix，已排除私密键），由调用方传入以免本文件依赖 Android 资源。
     */
    fun isWhitelistedBackupKey(key: String, sectionMatcher: (String) -> Boolean): Boolean {
        if (isBlockedKey(key)) return false
        if (isDynamicFamilyKey(key)) return true
        if (!isValidKeySyntax(key)) return false
        if (key in extraKnownKeys) return true
        if (key.startsWith("pref_scene_surface_")) return true
        return sectionMatcher(key)
    }

    /**
     * 校验并归一化单个配置值，非法返回 null（调用方跳过该键，不整包失败）。
     * 只接受 Boolean / 有限且不超界的 Number / 限长 String；嵌套对象/数组拒绝
     * （app_config 是字符串编码的 JSON，走递归校验后重序列化）。
     */
    fun sanitizeValue(key: String, value: Any?): Any? {
        if (isBlockedKey(key)) return null
        if (isAppConfigKey(key)) {
            val raw = value as? String ?: return null
            if (raw.length > MAX_APP_CONFIG_CHARS) return null
            val parsed = parseStrictJson(raw) as? Map<*, *> ?: return null
            val cleaned = sanitizeAppConfigObject(parsed, setOf("notification", "toast", "channels"))
                ?: return null
            return toJsonString(cleaned)
        }
        if (!isValidKeySyntax(key) && !isDynamicFamilyKey(key)) return null
        return when (value) {
            is Boolean -> value
            is Number -> {
                val d = value.toDouble()
                if (!d.isFinite() || kotlin.math.abs(d) > MAX_NUMBER_ABS) null else value
            }
            is String -> sanitizeString(key, value)
            else -> null
        }
    }

    private fun sanitizeString(key: String, value: String): String? {
        if (value.length > MAX_STRING_CHARS) return null
        // 双精度编码串 smuggle：解码后必须是有限值，防 NaN/Infinity 以字符串形态落盘。
        if (value.startsWith(ConfigStorageSchema.DOUBLE_PREFIX)) {
            val decoded = ConfigStorageSchema.decodeDouble(value) ?: return null
            if (!decoded.isFinite() || kotlin.math.abs(decoded) > MAX_NUMBER_ABS) return null
        }
        // 数值型键收到 "NaN"/"Infinity" 字符串时拒绝，防读取端 toDoubleOrNull 得到非有限值。
        if (ConfigStorageSchema.isDouble(key, 0.0) &&
            value.trim().let { it == "NaN" || it == "Infinity" || it == "-Infinity" || it == "+Infinity" }
        ) return null
        return value
    }

    /**
     * app_config 递归校验：顶层只允许 [allowedSubKeys]（notification/toast/channels），
     * 子字段必须在 ConfigStorageSchema 字段表内且类型与默认值类型一致；
     * channels.enabled 为限长字符串数组，channels.settings 为 渠道id -> 字段表。
     * 返回清洗后的新 Map（未知字段丢弃），结构根本非法返回 null。
     */
    fun sanitizeAppConfigObject(
        root: Map<*, *>,
        allowedSubKeys: Set<String>,
    ): Map<String, Any?>? {
        val out = LinkedHashMap<String, Any?>()
        for ((rawKey, rawValue) in root) {
            val key = rawKey as? String ?: return null
            if (key !in allowedSubKeys) continue
            when (key) {
                "notification" -> sanitizeFieldMap(rawValue, ConfigStorageSchema.notificationFields)
                    ?.let { out[key] = it }
                "toast" -> sanitizeFieldMap(rawValue, ConfigStorageSchema.toastFields)
                    ?.let { out[key] = it }
                "channels" -> sanitizeChannels(rawValue)?.let { out[key] = it }
            }
        }
        return out
    }

    private fun sanitizeFieldMap(
        value: Any?,
        fields: Map<String, ConfigStorageSchema.LegacyField>,
    ): Map<String, Any?>? {
        val map = value as? Map<*, *> ?: return null
        val out = LinkedHashMap<String, Any?>()
        for ((rawKey, rawValue) in map) {
            val key = rawKey as? String ?: continue
            val field = fields[key] ?: continue
            sanitizeFieldValue(rawValue, field.defaultValue)?.let { out[key] = it }
        }
        return out
    }

    private fun sanitizeChannels(value: Any?): Map<String, Any?>? {
        val map = value as? Map<*, *> ?: return null
        val out = LinkedHashMap<String, Any?>()
        for ((rawKey, rawValue) in map) {
            when (rawKey) {
                "enabled" -> {
                    val list = rawValue as? List<*> ?: continue
                    if (list.size > 1024) continue
                    val ids = list.mapNotNull { item ->
                        (item as? String)?.takeIf {
                            it.isNotEmpty() && it.length <= 512 &&
                                it.none { c -> c.isISOControl() }
                        }
                    }
                    out["enabled"] = ids.distinct()
                }
                "settings" -> {
                    val settings = rawValue as? Map<*, *> ?: continue
                    if (settings.size > 1024) continue
                    val cleaned = LinkedHashMap<String, Any?>()
                    for ((channelId, channelValue) in settings) {
                        val id = channelId as? String ?: continue
                        if (id.isEmpty() || id.length > 512 || id.any { it.isISOControl() }) continue
                        sanitizeFieldMap(channelValue, ConfigStorageSchema.channelFields)
                            ?.let { cleaned[id] = it }
                    }
                    out["settings"] = cleaned
                }
                // 未知子键丢弃
            }
        }
        return out
    }

    /** 字段类型与默认值类型对齐：Boolean/String/Number 互不冒充（island_enabled 兼容布尔写法）。 */
    private fun sanitizeFieldValue(value: Any?, defaultValue: Any): Any? = when (defaultValue) {
        is Boolean -> value as? Boolean
        is Number -> (value as? Number)?.takeIf {
            val d = it.toDouble()
            d.isFinite() && kotlin.math.abs(d) <= MAX_NUMBER_ABS
        }
        is String -> when (value) {
            is String -> value.takeIf { it.length <= MAX_FIELD_STRING_CHARS }
            is Boolean -> value.toString()
            else -> null
        }
        else -> null
    }

    // ── 严格 JSON 解析（纯 JVM）──────────────────────────────────────────────
    // org.json 会静默吞掉重复键、接受 NaN/Infinity 字面量；导入路径改用严格解析：
    // 重复键、非有限字面量、超深嵌套、尾随垃圾一律拒绝。返回 Map/List/String/
    // Long/Double/Boolean/null，非法返回 null。

    fun parseStrictJson(text: String): Any? {
        if (text.length > MAX_PAYLOAD_BYTES) return null
        val parser = StrictJsonParser(text)
        val value = parser.parseValue(0) ?: return null
        parser.skipWhitespace()
        return if (parser.atEnd()) value else null
    }

    /** 原文是否可安全交给 org.json（无重复键/NaN/超深嵌套）。 */
    fun isStrictJson(text: String): Boolean = parseStrictJson(text) != null

    private class StrictJsonParser(private val text: String) {
        private var pos = 0
        private var nodes = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos] in " \t\n\r") pos++
        }

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_JSON_DEPTH || ++nodes > MAX_JSON_NODES) return null
            skipWhitespace()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", NULL_SENTINEL)
                '-', in '0'..'9' -> parseNumber()
                else -> null
            }
        }

        private fun parseLiteral(word: String, value: Any): Any? {
            if (!text.startsWith(word, pos)) return null
            pos += word.length
            return value
        }

        private fun parseObject(depth: Int): Map<String, Any?>? {
            pos++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                if (pos >= text.length || text[pos] != '"') return null
                val key = parseString() ?: return null
                if (key in out) return null // 重复键
                skipWhitespace()
                if (pos >= text.length || text[pos] != ':') return null
                pos++
                val value = parseValue(depth + 1) ?: return null
                out[key] = if (value === NULL_SENTINEL) null else value
                skipWhitespace()
                if (pos >= text.length) return null
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> return null
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?>? {
            pos++ // [
            val out = ArrayList<Any?>()
            skipWhitespace()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                val value = parseValue(depth + 1) ?: return null
                out.add(if (value === NULL_SENTINEL) null else value)
                skipWhitespace()
                if (pos >= text.length) return null
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> return null
                }
            }
        }

        private fun parseString(): String? {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= text.length) return null
                        when (val e = text[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) return null
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    c.isISOControl() -> return null
                    else -> sb.append(c)
                }
                if (sb.length > MAX_APP_CONFIG_CHARS) return null
            }
            return null
        }

        private fun parseNumber(): Number? {
            val start = pos
            if (text[pos] == '-') pos++
            if (pos >= text.length) return null
            when {
                text[pos] == '0' -> pos++
                text[pos] in '1'..'9' -> while (pos < text.length && text[pos].isDigit()) pos++
                else -> return null
            }
            var isDouble = false
            if (pos < text.length && text[pos] == '.') {
                isDouble = true
                pos++
                if (pos >= text.length || !text[pos].isDigit()) return null
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isDouble = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                if (pos >= text.length || !text[pos].isDigit()) return null
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            val raw = text.substring(start, pos)
            return if (isDouble) {
                raw.toDoubleOrNull()?.takeIf { it.isFinite() }
            } else {
                raw.toLongOrNull() ?: raw.toDoubleOrNull()?.takeIf { it.isFinite() }
            }
        }

        companion object {
            private val NULL_SENTINEL = Any()
        }
    }

    /** 把清洗后的 Map/List/原语重序列化为 JSON（app_config 落盘用）。 */
    fun toJsonString(value: Any?): String {
        val sb = StringBuilder()
        writeJson(sb, value)
        return sb.toString()
    }

    private fun writeJson(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value.toString())
            is Number -> sb.append(value.toString())
            is String -> writeJsonString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeJsonString(sb, k.toString())
                    sb.append(':')
                    writeJson(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) sb.append(',')
                    writeJson(sb, item)
                }
                sb.append(']')
            }
            else -> writeJsonString(sb, value.toString())
        }
    }

    private fun writeJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.isISOControl()) {
                    sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    // ── 流式限长读取 ─────────────────────────────────────────────────────────

    /**
     * 流式读取至多 [maxBytes] 字节，超限立即中止抛 [IOException]，
     * 不先全量读入再判长度（防大文件/解压炸弹撑爆内存）。
     */
    fun readCapped(input: InputStream, maxBytes: Int = MAX_PAYLOAD_BYTES): ByteArray {
        val buffer = ByteArray(8192)
        val output = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("Payload too large")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    // ── Hub 云端 ─────────────────────────────────────────────────────────────

    private val HUB_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

    /** 云端 id 只允许 uuid 形态字符，防 `../` 路径注入与查询串拼接。 */
    fun isValidHubId(id: String): Boolean = HUB_ID_REGEX.matches(id)

    /**
     * 重定向目标校验：必须 https、域名与固定 Hub 域名一致、端口默认/443。
     * 每跳都校验，调用方限制总跳数 ≤3。
     */
    fun isAllowedHubRedirect(location: String, baseHost: String): Boolean {
        val url = runCatching { URL(location) }.getOrNull() ?: return false
        return url.protocol == "https" && url.host == baseHost &&
            (url.port == -1 || url.port == 443) && url.userInfo == null
    }
}
