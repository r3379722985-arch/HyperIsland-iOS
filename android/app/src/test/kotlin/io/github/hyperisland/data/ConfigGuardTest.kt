package io.github.hyperisland.data

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 安全回归：13 类恶意样本（越界/私密/端点/大小写/空格/别名/嵌套/重复键/
 * NaN/超大/错类型/超2MB/空）+ 合法回归。纯 JVM，不依赖 Android/org.json。
 */
class ConfigGuardTest {
    // 模拟分节并集匹配：appearance_background 前缀 + ai 分节 exact（含端点键，靠 guard 挡）。
    private val sectionMatcher: (String) -> Boolean = { key ->
        key.startsWith("pref_island_bg_") || key in setOf("pref_ai_enabled", "pref_ai_url")
    }

    @Test fun outOfScopeKeyRejected() {
        assertFalse(ConfigGuard.isWhitelistedBackupKey("pref_evil_key", sectionMatcher))
        assertFalse(ConfigGuard.isWhitelistedBackupKey("other_key", sectionMatcher))
        assertNull(ConfigGuard.sanitizeValue("pref_evil_key", true)?.takeIf {
            ConfigGuard.isWhitelistedBackupKey("pref_evil_key", sectionMatcher)
        })
    }

    @Test fun privateKeyRejected() {
        assertTrue(ConfigGuard.isBlockedKey("pref_ai_api_key"))
        assertTrue(ConfigGuard.isBlockedKey("pref_home_assistant_token"))
        assertFalse(ConfigGuard.isWhitelistedBackupKey("pref_ai_api_key", sectionMatcher))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_api_key", "secret"))
    }

    @Test fun endpointKeyRejected() {
        // 即使分节 exact 含端点键，guard 仍挡下。
        assertFalse(ConfigGuard.isWhitelistedBackupKey("pref_ai_url", sectionMatcher))
        assertFalse(ConfigGuard.isWhitelistedBackupKey("pref_home_assistant_url", sectionMatcher))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_url", "https://evil.example"))
    }

    @Test fun caseVariantRejected() {
        assertFalse(ConfigGuard.isValidKeySyntax("PREF_AI_ENABLED"))
        assertFalse(ConfigGuard.isValidKeySyntax("pref_AI_enabled"))
        assertFalse(ConfigGuard.isWhitelistedBackupKey("Pref_Ai_Api_Key", sectionMatcher))
    }

    @Test fun whitespaceKeyRejected() {
        assertFalse(ConfigGuard.isValidKeySyntax(" pref_ai_enabled"))
        assertFalse(ConfigGuard.isValidKeySyntax("pref_ai_enabled "))
        assertFalse(ConfigGuard.isValidKeySyntax("pref_ai enabled"))
        assertFalse(ConfigGuard.isDynamicFamilyKey("pref_app_config_ com.example.app"))
    }

    @Test fun aliasKeyRejected() {
        // flutter. 存储前缀别名、贴前缀别名、路径注入包名。
        assertFalse(ConfigGuard.isWhitelistedBackupKey("flutter.pref_ai_enabled", sectionMatcher))
        assertFalse(ConfigGuard.isDynamicFamilyKey("pref_app_config_../evil"))
        assertFalse(ConfigGuard.isDynamicFamilyKey("pref_app_config_com.example.app/evil"))
        assertFalse(ConfigGuard.isValidPackageName("com.example..app"))
    }

    @Test fun nestedObjectRejected() {
        assertNull(ConfigGuard.sanitizeValue("pref_ai_enabled", mapOf("x" to 1L)))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_enabled", listOf(1L, 2L)))
        // app_config 嵌套未知字段被剥离，合法字段保留。
        val cleaned = ConfigGuard.sanitizeValue(
            "pref_app_config_com.example.app",
            """{"notification":{"enabled":true,"evil":{"deep":1}},"unknown":{"a":1}}""",
        ) as String
        assertTrue(cleaned.contains("\"enabled\":true"))
        assertFalse(cleaned.contains("evil"))
        assertFalse(cleaned.contains("unknown"))
    }

    @Test fun duplicateKeyRejected() {
        assertNull(ConfigGuard.parseStrictJson("""{"a":1,"a":2}"""))
        assertFalse(ConfigGuard.isStrictJson("""{"settings":{"pref_ai_enabled":true,"pref_ai_enabled":false}}"""))
        assertNull(ConfigGuard.sanitizeValue(
            "pref_app_config_com.example.app",
            """{"toast":{"forward":true,"forward":false}}""",
        ))
    }

    @Test fun nanInfinityRejected() {
        assertNull(ConfigGuard.parseStrictJson("""{"a":NaN}"""))
        assertNull(ConfigGuard.parseStrictJson("""{"a":Infinity}"""))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_temperature", Double.NaN))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_temperature", Double.POSITIVE_INFINITY))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_temperature", "NaN"))
        assertNull(ConfigGuard.sanitizeValue(
            "pref_ai_temperature",
            ConfigStorageSchema.DOUBLE_PREFIX + "NaN",
        ))
    }

    @Test fun oversizedValueRejected() {
        assertNull(ConfigGuard.sanitizeValue("pref_ai_timeout", 999_999_999_999L))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_timeout", -999_999_999_999L))
        assertNull(ConfigGuard.sanitizeValue("pref_ai_prompt", "x".repeat(100_000)))
        assertNull(ConfigGuard.parseStrictJson("[".repeat(100) + "]".repeat(100)))
    }

    @Test fun wrongTypeRejected() {
        // app_config 字段类型与默认值对齐：布尔字段收到字符串/对象被剥离。
        val cleaned = ConfigGuard.sanitizeValue(
            "pref_app_config_com.example.app",
            """{"toast":{"forward":"yes","block":true},"channels":{"enabled":"notalist"}}""",
        ) as String
        assertFalse(cleaned.contains("forward"))
        assertTrue(cleaned.contains("\"block\":true"))
        assertFalse(cleaned.contains("enabled"))
        // app_config 本身必须是字符串编码 JSON，对象形态拒绝。
        assertNull(ConfigGuard.sanitizeValue(
            "pref_app_config_com.example.app", mapOf("toast" to mapOf("forward" to true)),
        ))
    }

    @Test fun over2MbRejectedStreaming() {
        val big = ByteArray(ConfigGuard.MAX_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        try {
            ConfigGuard.readCapped(ByteArrayInputStream(big))
            fail("expected IOException")
        } catch (expected: IOException) {
            // 超限中止
        }
        val exact = ByteArray(ConfigGuard.MAX_PAYLOAD_BYTES) { 'a'.code.toByte() }
        assertEquals(ConfigGuard.MAX_PAYLOAD_BYTES, ConfigGuard.readCapped(ByteArrayInputStream(exact)).size)
    }

    @Test fun emptyRejected() {
        assertNull(ConfigGuard.parseStrictJson(""))
        assertNull(ConfigGuard.parseStrictJson("{}")?.let { (it as Map<*, *>)["settings"] })
        assertFalse(ConfigGuard.isValidKeySyntax(""))
        assertFalse(ConfigGuard.isValidHubId(""))
    }

    @Test fun hubIdAndRedirectValidation() {
        assertTrue(ConfigGuard.isValidHubId("550e8400-e29b-41d4-a716-446655440000"))
        assertFalse(ConfigGuard.isValidHubId("../admin"))
        assertFalse(ConfigGuard.isValidHubId("a/b"))
        assertFalse(ConfigGuard.isValidHubId("a?x=1"))
        val host = "hyperisland-hub.1812z.top"
        assertTrue(ConfigGuard.isAllowedHubRedirect("https://$host/api/configs", host))
        assertFalse(ConfigGuard.isAllowedHubRedirect("http://$host/api/configs", host))
        assertFalse(ConfigGuard.isAllowedHubRedirect("https://evil.example/api", host))
        assertFalse(ConfigGuard.isAllowedHubRedirect("https://$host@evil.example/api", host))
        assertFalse(ConfigGuard.isAllowedHubRedirect("https://$host:8443/api", host))
    }

    @Test fun legitimateValuesPass() {
        assertTrue(ConfigGuard.isWhitelistedBackupKey("pref_island_bg_color", sectionMatcher))
        assertTrue(ConfigGuard.isWhitelistedBackupKey("pref_locale", sectionMatcher))
        assertTrue(ConfigGuard.isWhitelistedBackupKey("pref_app_config_com.example.app", sectionMatcher))
        assertTrue(ConfigGuard.isWhitelistedBackupKey("pref_toast_forward_com.example.app", sectionMatcher))
        assertEquals(true, ConfigGuard.sanitizeValue("pref_ai_enabled", true))
        assertEquals(42L, ConfigGuard.sanitizeValue("pref_ai_timeout", 42L))
        assertEquals(0.7, ConfigGuard.sanitizeValue("pref_ai_temperature", 0.7))
        assertEquals("#FF0000", ConfigGuard.sanitizeValue("pref_island_bg_color", "#FF0000"))
        val appConfig = ConfigGuard.sanitizeValue(
            "pref_app_config_com.example.app",
            """{"notification":{"enabled":true},"channels":{"enabled":["chat"],"settings":{"chat":{"template":"generic_progress","status_bar_icon":1}}}}""",
        )
        assertNotNull(appConfig)
        assertTrue((appConfig as String).contains("generic_progress"))
        val parsed = ConfigGuard.parseStrictJson(
            """{"version":2,"settings":{"pref_ai_enabled":true,"pref_ai_temperature":0.7}}""",
        ) as Map<*, *>
        assertEquals(2L, parsed["version"])
    }
}
