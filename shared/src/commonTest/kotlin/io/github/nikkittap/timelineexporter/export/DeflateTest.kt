package io.github.nikkittap.timelineexporter.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Runs on the iOS simulator too, where deflate is the system zlib. */
class DeflateTest {
    @Test
    fun crcMatchesTheStandardCheckValue() {
        assertEquals(0xCBF43926.toInt(), crc32("123456789".encodeToByteArray()))
    }

    @Test
    fun repetitiveTextShrinks() {
        val data = "<trkpt lat=\"50.0\" lon=\"10.0\">".repeat(2_000).encodeToByteArray()
        val packed = assertNotNull(deflateRaw(data))
        assertTrue(packed.size < data.size / 20, "packed to ${packed.size}")
    }
}
