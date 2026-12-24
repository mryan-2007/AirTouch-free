package dev.gestureos.service

import android.os.SystemClock
import androidx.camera.view.TransformExperimental
import dev.gestureos.camera.TrackingFrame
import dev.gestureos.cursor.PointerSample
import dev.gestureos.cursor.Reason
import dev.gestureos.cursor.Source
import dev.gestureos.cursor.Tracking
import java.util.Locale
import dev.gestureos.face.InputMode
import dev.gestureos.gaze.GazeOutput
import dev.gestureos.gaze.GazeStatus

/** Main-thread counters only. No coordinates, pixels or predictions are retained. */
@androidx.annotation.OptIn(TransformExperimental::class)
object SessionStats {
    private class Samples {
        val data = FloatArray(240)
        var n = 0
        fun add(ms: Float) { data[n++ % data.size] = ms }
        fun percentile(p: Int): Float {
            if (n == 0) return -1f
            val sample = data.copyOf(minOf(n,data.size)).sortedArray()
            return sample[(p * sample.size + 99) / 100 - 1]
        }
    }
    private val handTimes = Samples()
    private val faceTimes = Samples()
    private val comparisons = mutableMapOf<InputMode,String>()
    private var mode = InputMode.HAND
    private var gazeStatus = GazeStatus.LOST
    private var faceFps = 0f
    private var faceTime = -1f
    private val latency = LongArray(240)
    private val draws = ArrayDeque<Long>()
    private var count = 0
    private var camera = 0f
    private var inference = 0f
    private var prep = 0f
    private var detect = 0f
    private var gesture = 0f
    private var dispatch = 0f
    private var delivery = -1L
    private var total = 0L
    private var base = 0L
    private var started = 0L
    private var losses = 0
    private var lostAt = -1L
    private var recovery = 0L
    private var state = Tracking.DISENGAGED
    private var source = Source.NONE
    private var reason = Reason.CLUTCH
    private var delegate = "—"
    private var trial = false
    private var lastFrame = -1L

    fun reset(newCamera: Boolean = false) {
        if (newCamera) { total = 0; comparisons.clear() }
        handTimes.n = 0
        faceTimes.n = 0
        faceTime = -1f
        faceFps = 0f
        base = total
        started = SystemClock.uptimeMillis()
        count = 0
        draws.clear()
        losses = 0
        recovery = 0
        lostAt = -1
        camera = 0f
        inference = 0f
        prep = 0f
        detect = 0f
        gesture = 0f
        dispatch = 0f
        delivery = -1
        lastFrame = -1
        state = Tracking.DISENGAGED
        source = Source.NONE
        reason = Reason.CLUTCH
    }

    fun frame(frame: TrackingFrame) {
        if (mode != frame.plan.mode) {
            if (lastFrame >= 0) comparisons[mode] = summary(numeric = true)
            mode = frame.plan.mode
            reset()
        }
        if (mode.usesHand && !frame.comparing) handTimes.add(frame.inferenceMs)
        frame.face?.takeIf { it.count >= 0 }?.let { faceTime = it.costMs; faceTimes.add(faceTime) }
        faceFps = frame.faceFps
        camera = frame.cameraFps
        inference = frame.processedFps
        prep = frame.preprocessMs
        delivery = frame.captureDelayMs ?: -1
        detect = frame.inferenceMs
        gesture = frame.gestureMs
        dispatch = 0f
        total = maxOf(total, frame.dropped)
        delegate = frame.delegate
        trial = frame.comparing
        lastFrame = frame.observedAtMs
    }

    fun pointer(p: PointerSample, costNs: Long = 0) {
        val now = SystemClock.uptimeMillis()
        if (p.state == Tracking.DISENGAGED) lostAt = -1
        else if (p.actionable && lostAt >= 0) {
            recovery = now - lostAt
            lostAt = -1
        } else if (!p.actionable && lostAt < 0 && state == Tracking.TRACKING) {
            losses++
            lostAt = now
        }
        state = p.state
        source = p.source
        reason = p.reason
        if (costNs > 0) dispatch = costNs / 1_000_000f
    }

    fun gaze(value: GazeOutput, costNs: Long) {
        val now = SystemClock.uptimeMillis()
        val lost = value.status == GazeStatus.LOST || value.status == GazeStatus.RECENTER
        if (lost && lostAt < 0 && gazeStatus != GazeStatus.LOST && gazeStatus != GazeStatus.RECENTER) {
            lostAt = now
            losses++
        } else if (!lost && lostAt >= 0) {
            recovery = now-lostAt
            lostAt = -1
        }
        gazeStatus = value.status
        dispatch = costNs / 1_000_000f
    }

    fun draw(at: Long?) {
        val now = SystemClock.uptimeMillis()
        draws.addLast(now)
        prune(now)
        if (at != null && at in started..now) {
            latency[count % latency.size] = now - at
            count++
        }
    }

    private fun prune(now: Long) {
        while (draws.isNotEmpty() && now - draws.first() >= 1000) draws.removeFirst()
    }

    fun summary(numeric: Boolean = false): String {
        val now = SystemClock.uptimeMillis()
        prune(now)
        val n = minOf(count, latency.size)
        val sorted = latency.copyOf(n).sortedArray()
        fun percentile(pct: Int) = if (n == 0) -1L else sorted[(n * pct + 99) / 100 - 1]
        val recent = now - lastFrame < 1500
        val values = String.format(Locale.US,
            "camera_fps=%.1f hand_fps=%.1f draw_fps=%d\n" +
                "face_fps=%.1f face_ms=%.1f face_p50=%.1f face_p95=%.1f\n" +
                "hand_p50=%.1f hand_p95=%.1f\n" +
                "delivery_ms=%d pack_ms=%.2f inference_ms=%.2f gestures_ms=%.2f\n" +
                "draw_ms=%d median_ms=%d p95_ms=%d samples=%d\n" +
                "drops_est=%d losses=%d losses_min=%.1f recovery_ms=%d seconds=%d",
            if (recent) camera else 0f, if (recent) inference else 0f, draws.size,
            if (recent) faceFps else 0f, faceTime, faceTimes.percentile(50), faceTimes.percentile(95),
            handTimes.percentile(50), handTimes.percentile(95), delivery, prep, detect, gesture + dispatch,
            if (count == 0) -1L else latency[(count - 1) % latency.size], percentile(50), percentile(95), n,
            total - base, losses, losses * 60000f / (now - started).coerceAtLeast(1), recovery, (now - started) / 1000)
        if (numeric) return values
        val detail = if (mode == InputMode.EYE_CONTROL) gazeStatus.name else "$source · $state · $reason"
        val active = "$mode · $delegate${if (trial) " (trial)" else ""} · $detail\n$values"
        return active + comparisons.filterKeys { it != mode }.entries.joinToString("") {
            "\n\n${it.key}\n${it.value}"
        }
    }
}
