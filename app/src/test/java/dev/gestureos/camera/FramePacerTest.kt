package dev.gestureos.camera

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class FramePacerTest {
    @Test fun fractionalCapAndMonotonicSensorTime() {
        for (hz in listOf(12, 24, 30)) {
            val gate = FramePacer(hz)
            assertEquals(hz, (0 until 30).count { gate.accept(it * 1_000_000_000L / 30) })
            assertFalse(gate.accept(10))
            assertTrue(gate.accept(2_000_000_000))
            assertFalse(gate.accept(2_000_000_000))
        }
    }
    @Test fun packOnlyCroppedRowsAndPreserveCameraBuffer() {
        val raw = ByteBuffer.allocateDirect(64)
        for (i in 0..63) raw.put(i, i.toByte())
        val packer = RgbaInput()
        val packed = packer.pack(raw, 16, 1, 1, 2, 2)
        assertEquals(16, packed.remaining())
        assertEquals(20, packed[0].toInt())
        assertEquals(36, packed[8].toInt())
        assertSame(packed, packer.pack(raw, 16, 1, 1, 2, 2))
        assertEquals(0, raw.position())
        assertEquals(64, raw.limit())
        assertEquals(64, packer.pack(raw, 16, 0, 0, 4, 4).remaining())
    }
}
