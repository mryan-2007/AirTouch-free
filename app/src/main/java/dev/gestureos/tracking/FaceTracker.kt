package dev.gestureos.tracking

import android.content.Context
import android.os.SystemClock
import com.google.mediapipe.framework.image.ByteBufferImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import dev.gestureos.face.FaceGeometry
import dev.gestureos.face.FaceSample
import dev.gestureos.recognition.Point3
import java.nio.ByteBuffer

/** Worker confined. The second result slot is only a veto for ambiguous frames. */
class FaceTracker(private val context: Context, trial: Boolean) : AutoCloseable {
    var delegate = Delegate.CPU
        private set
    var comparing = trial
        private set
    private val costs = mutableListOf<Float>()
    private var attempts = 0
    private var baseline = 0f
    private var tracker: FaceLandmarker? = create()
    private fun create() = FaceLandmarker.createFromOptions(context, FaceLandmarker.FaceLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").setDelegate(delegate).build())
        .setRunningMode(RunningMode.VIDEO).setNumFaces(2)
        .setMinFaceDetectionConfidence(0.65f).setMinFacePresenceConfidence(0.65f)
        .setMinTrackingConfidence(0.6f).setOutputFaceBlendshapes(true)
        .setOutputFacialTransformationMatrixes(true).build())

    fun detect(pixels: ByteBuffer, width: Int, height: Int, at: Long): FaceSample {
        val testing = comparing
        try {
            val sample = infer(pixels,width,height,at)
            if (!testing) return sample
            // Same worker, sequential trials, no control frames until a delegate is selected.
            if (++attempts > 4 && sample.face?.safe == true) costs.add(sample.costMs)
            if (costs.size == 15) {
                val median = costs.sorted()[7]
                if (delegate == Delegate.CPU) {
                    baseline = median
                    switch(Delegate.GPU)
                } else {
                    comparing = false
                    if (median >= baseline*.9f) switch(Delegate.CPU)
                }
            } else if (attempts >= 90) {
                comparing = false
                if (delegate != Delegate.CPU) switch(Delegate.CPU)
            }
        } catch (error: RuntimeException) {
            if (delegate == Delegate.CPU) throw error
            fallback()
        } catch (error: LinkageError) {
            if (delegate == Delegate.CPU) throw error
            fallback()
        }
        return FaceSample(at,null,-1)
    }

    private fun switch(next: Delegate) {
        close()
        delegate = next
        tracker = create()
        costs.clear()
        attempts = 0
    }

    private fun fallback() {
        comparing = false
        switch(Delegate.CPU)
    }

    private fun infer(pixels: ByteBuffer, width: Int, height: Int, at: Long): FaceSample {
        val start = SystemClock.elapsedRealtimeNanos()
        val image = ByteBufferImageBuilder(pixels.duplicate(), width, height, MPImage.IMAGE_FORMAT_RGBA).build()
        try {
            val r = checkNotNull(tracker).detectForVideo(image, at)
            val count = r.faceLandmarks().size
            val face = if (count == 1 && r.faceBlendshapes().isPresent && r.facialTransformationMatrixes().isPresent) {
                val mesh = r.faceLandmarks()[0]
                // Read only the eye contours, irises and pose anchors needed by FaceGeometry.
                val points = object : AbstractList<Point3>() {
                    override val size get() = mesh.size
                    override fun get(index: Int) = mesh[index].let { Point3(it.x(),it.y(),it.z()) }
                }
                FaceGeometry.measure(points,
                    r.faceBlendshapes().get().singleOrNull()?.associate { it.categoryName() to it.score() }.orEmpty(),
                    r.facialTransformationMatrixes().get().singleOrNull() ?: floatArrayOf(), width, height)
            } else null
            return FaceSample(at, face, count, (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000f)
        } finally {
            image.close()
        }
    }
    override fun close() {
        tracker?.close()
        tracker = null
    }
}
