package dev.gestureos.camera

import java.nio.ByteBuffer

/** Advance a fractional deadline instead of discarding every other 30 Hz frame at a 24 Hz cap. */
class FramePacer(fps: Int) {
    private val interval = 1_000_000_000L / fps
    private var next = 0L
    private var last = -1L
    fun accept(sensorNs: Long): Boolean {
        if (sensorNs <= last) return false
        last = sensorNs
        if (sensorNs + 1_000_000L < next) return false
        next = if (sensorNs - next >= interval) sensorNs + interval else next + interval
        return true
    }
}

/** Tight planes can be borrowed until synchronous inference finishes. Copy only padded/cropped rows. */
class RgbaInput {
    private var storage: ByteBuffer? = null

    fun pack(source: ByteBuffer, stride: Int, x: Int, y: Int, width: Int, height: Int): ByteBuffer {
        val row = width * 4
        val bytes = row * height
        val input = source.duplicate()
        val first = y * stride + x * 4
        if (stride == row && input.isDirect) {
            input.position(first)
            input.limit(first + bytes)
            return input.slice()
        }
        val target = storage?.takeIf { it.capacity() == bytes }
            ?: ByteBuffer.allocateDirect(bytes).also { storage = it }
        target.clear()
        for (i in 0 until height) {
            val offset = first + i * stride
            input.limit(offset + row)
            input.position(offset)
            target.put(input)
        }
        target.flip()
        return target
    }
}
