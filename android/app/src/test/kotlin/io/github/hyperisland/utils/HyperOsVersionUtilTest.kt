package io.github.hyperisland.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HyperOsVersionUtilTest {

    @Test
    fun parsesSupportedMajorVersions() {
        assertEquals(3, HyperOsVersionUtil.parseMajorVersion("HyperOS 3.0"))
        assertEquals(4, HyperOsVersionUtil.parseMajorVersion("OS4.0.2"))
        assertEquals(4, HyperOsVersionUtil.parseMajorVersion("hyperos-4"))
        assertEquals(3, HyperOsVersionUtil.parseMajorVersion("  OS 3  "))
    }

    @Test
    fun rejectsUnknownOrUnsupportedVersions() {
        // 未知/其他版本返回 null，上层按 0（未识别）处理，不误判支持。
        assertNull(HyperOsVersionUtil.parseMajorVersion(""))
        assertNull(HyperOsVersionUtil.parseMajorVersion("MIUI 14"))
        assertNull(HyperOsVersionUtil.parseMajorVersion("HyperOS 2.0"))
        assertNull(HyperOsVersionUtil.parseMajorVersion("HyperOS 5.0"))
        assertNull(HyperOsVersionUtil.parseMajorVersion("unknown"))
    }
}
