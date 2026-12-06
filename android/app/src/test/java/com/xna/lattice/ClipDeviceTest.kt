// ClipDeviceTest.kt — 设备表持久化单测：
//   地址（host/port）是运行期发现信息，不持久化；旧数据里的地址字段解码时忽略。
package com.xna.lattice

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipDeviceTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun addressIsNotPersisted() {
        val d = ClipSync.Device(name = "fedora", host = "192.168.11.242", port = 8977, enabled = true)
        assertEquals("""{"name":"fedora","enabled":true}""", json.encodeToString(d))
    }

    @Test
    fun oldAddressFieldsAreIgnoredOnDecode() {
        val d = json.decodeFromString<ClipSync.Device>(
            """{"name":"fedora","host":"192.168.11.242","port":8977,"enabled":true}""",
        )
        assertEquals("", d.host)
        assertEquals(0, d.port)
        assertTrue(d.enabled)
    }
}
