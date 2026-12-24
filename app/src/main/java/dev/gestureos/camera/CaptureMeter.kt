package dev.gestureos.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock

/** Capture completion is independent of the analysis worker, including CameraX backpressure. */
class CaptureMeter : CameraCaptureSession.CaptureCallback() {
    @Volatile var count = 0L
        private set
    @Volatile var fps = 0f
        private set
    private var start = 0L
    private var base = 0L
    private val timestamps = LongArray(16)
    private val arrival = LongArray(16)

    @Synchronized
    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        val ns = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
        val index = (count % timestamps.size).toInt()
        timestamps[index] = ns
        arrival[index] = SystemClock.uptimeMillis()
        count++
        if (ns - start >= 1_000_000_000L) {
            if (start > 0) fps = (count - base) * 1_000_000_000f / (ns - start)
            start = ns
            base = count
        }
    }

    @Synchronized
    fun arrivalAt(ns: Long): Long? = timestamps.indexOf(ns).takeIf { it >= 0 }?.let { arrival[it] }
}
