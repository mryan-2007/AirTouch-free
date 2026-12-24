package dev.gestureos.tracking

import android.content.Context
import android.os.SystemClock
import com.google.mediapipe.framework.image.ByteBufferImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import dev.gestureos.recognition.Point3
import dev.gestureos.recognition.RecognitionConfig
import java.nio.ByteBuffer

data class HandResult(
    val normalizedLandmarks: List<Point3>,
    val inferenceMs: Float,
    val side: String?,
    val delegate: String,
    val transitioning: Boolean,
)

/** Synchronous VIDEO tracking keeps buffer lifetime and backpressure on one CameraX worker. */
class HandTracker(private val context: Context, private val config: RecognitionConfig) : AutoCloseable {
    private fun create(delegate: Delegate) = HandLandmarker.createFromOptions(
        context,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(config.minDetectionConfidence)
            .setMinHandPresenceConfidence(config.minPresenceConfidence)
            .setMinTrackingConfidence(config.minTrackingConfidence)
            .build(),
    )

    private var active = Delegate.CPU
    private var landmarker: HandLandmarker? = create(active)
    private var comparing = config.compareGpu
    private var cpuMedian = 0f
    private val samples = ArrayList<Float>(20)
    private var attempts = 0

    private fun switchTo(delegate: Delegate) {
        landmarker?.close()
        landmarker = null
        active = delegate
        landmarker = create(delegate)
        samples.clear()
        attempts = 0
    }

    private fun fallback(): HandResult {
        comparing = false
        switchTo(Delegate.CPU)
        return HandResult(emptyList(), 0f, null, active.name, true)
    }

    fun detect(pixels: ByteBuffer, width: Int, height: Int, timestampMs: Long): HandResult {
        val image = ByteBufferImageBuilder(pixels.duplicate(), width, height, MPImage.IMAGE_FORMAT_RGBA).build()
        try {
            val start = SystemClock.elapsedRealtimeNanos()
            val result = checkNotNull(landmarker).detectForVideo(image, timestampMs)
            val ms = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000f
            val hand = result.landmarks().firstOrNull()
            val side = result.handedness().firstOrNull()?.firstOrNull()?.takeIf { it.score() >= 0.8f }?.categoryName()
            val delegate = active.name
            val trial = comparing
            if (trial) {
                // Sequential trial, no second pipeline. Compare only hand-present frames after warm-up.
                attempts++
                if (!hand.isNullOrEmpty() && attempts > 4) samples.add(ms)
                if (samples.size >= 15) {
                    val median = samples.sorted()[7]
                    if (active == Delegate.CPU) {
                        cpuMedian = median
                        switchTo(Delegate.GPU)
                    } else {
                        comparing = false
                        if (median >= cpuMedian * 0.90f) switchTo(Delegate.CPU)
                    }
                } else if (attempts >= 90) {
                    comparing = false
                    if (active != Delegate.CPU) switchTo(Delegate.CPU)
                }
            }
            return HandResult(hand?.map { Point3(it.x(), it.y(), it.z()) }.orEmpty(), ms, side, delegate, trial)
        } catch (error: RuntimeException) {
            if (active == Delegate.CPU) throw error
            return fallback()
        } catch (error: LinkageError) {
            if (active == Delegate.CPU) throw error
            return fallback()
        } finally {
            image.close()
        }
    }

    override fun close() { landmarker?.close() }
}
