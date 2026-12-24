package dev.gestureos.tracking

import android.content.Context
import android.os.SystemClock
import com.google.mediapipe.framework.image.ByteBufferImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import dev.gestureos.face.FaceGeometry
import dev.gestureos.face.FaceSample
import dev.gestureos.recognition.Point3
import java.nio.ByteBuffer

/** Worker confined. The second result slot is only a veto for ambiguous frames. */
class FaceTracker(context: Context) : AutoCloseable {
    private val tracker = FaceLandmarker.createFromOptions(context, FaceLandmarker.FaceLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
        .setRunningMode(RunningMode.VIDEO).setNumFaces(2)
        .setMinFaceDetectionConfidence(0.65f).setMinFacePresenceConfidence(0.65f)
        .setMinTrackingConfidence(0.6f).setOutputFaceBlendshapes(true)
        .setOutputFacialTransformationMatrixes(true).build())

    fun detect(pixels: ByteBuffer, width: Int, height: Int, at: Long): FaceSample {
        val start = SystemClock.elapsedRealtimeNanos()
        val image = ByteBufferImageBuilder(pixels.duplicate(), width, height, MPImage.IMAGE_FORMAT_RGBA).build()
        try {
            val r = tracker.detectForVideo(image, at)
            val count = r.faceLandmarks().size
            val face = if (count == 1 && r.faceBlendshapes().isPresent && r.facialTransformationMatrixes().isPresent) {
                FaceGeometry.measure(r.faceLandmarks()[0].map { Point3(it.x(), it.y(), it.z()) },
                    r.faceBlendshapes().get().singleOrNull()?.associate { it.categoryName() to it.score() }.orEmpty(),
                    r.facialTransformationMatrixes().get().singleOrNull() ?: floatArrayOf(), width, height)
            } else null
            return FaceSample(at, face, count, (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000f)
        } finally {
            image.close()
        }
    }
    override fun close() = tracker.close()
}
