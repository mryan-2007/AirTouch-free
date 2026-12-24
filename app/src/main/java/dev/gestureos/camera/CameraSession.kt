package dev.gestureos.camera

import android.content.Context
import android.os.PowerManager
import dev.gestureos.face.FaceSample
import dev.gestureos.face.VisionPlan
import dev.gestureos.face.VisionSession
import dev.gestureos.tracking.FaceTracker
import dev.gestureos.tracking.HandResult
import android.graphics.PixelFormat
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorSettings
import dev.gestureos.tracking.TipPatchTracker
import java.util.concurrent.atomic.AtomicLong
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.TransformExperimental
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import dev.gestureos.recognition.Gesture
import dev.gestureos.recognition.GestureClassifier
import dev.gestureos.recognition.GestureStateMachine
import dev.gestureos.recognition.LandmarkSmoother
import dev.gestureos.recognition.Point3
import dev.gestureos.recognition.Recognition
import dev.gestureos.recognition.RecognitionConfig
import dev.gestureos.recognition.isotropicLandmarks
import dev.gestureos.tracking.HandTracker
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@androidx.annotation.OptIn(TransformExperimental::class)
data class TrackingFrame(
    val landmarks: List<Point3>,
    val sourceTransform: OutputTransform,
    val sensorRotation: Int,
    val width: Int,
    val height: Int,
    val rawGesture: Gesture,
    val recognition: Recognition,
    val inferenceMs: Float,
    val pipelineMs: Float,
    val processedFps: Float,
    val throttleSkips: Long,
    val observedAtMs: Long,
    val sessionGeneration: Long,
    val orientationGeneration: Long,
    val displayRotation: Int,
    val side: String?,
    val patch: CursorPoint?,
    val delegate: String,
    val comparing: Boolean,
    val cameraFps: Float,
    val preprocessMs: Float,
    val gestureMs: Float,
    val dropped: Long,
    val captureDelayMs: Long?,
    val plan: VisionPlan,
    val face: FaceSample?,
    val faceFps: Float,
    val sequence: Long,
)

/** Service-owned capture and inference. Preview attachment never creates another camera session. */
@androidx.annotation.OptIn(TransformExperimental::class)
class CameraSession(
    context: Context,
    private val owner: LifecycleOwner,
    initialRotation: Int,
    private val sessionGeneration: Long,
    private val config: RecognitionConfig,
    private val onFrame: (TrackingFrame) -> Unit,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = ContextCompat.getMainExecutor(context)
    private val worker = Executors.newSingleThreadExecutor()
    private val closed = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private data class CaptureOrientation(val displayRotation: Int, val imageRotation: Int, val generation: Long)
    private val orientation = AtomicReference(CaptureOrientation(initialRotation, -1, 0))
    private var cameraInfo: CameraInfo? = null
    private var rotation = initialRotation
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var tracker: HandTracker? = null
    private var faceTracker: FaceTracker? = null
    private var schedule = FaceSchedule()
    private var plan: VisionPlan? = null
    private var faceCount = 0
    private var faceFps = 0f
    private var thermalAt = -1L
    private var hot = false
    private var lastProcessed = -1L
    private val power = context.getSystemService(PowerManager::class.java)
    private var cameraState: LiveData<CameraState>? = null
    private var cameraObserver: Observer<CameraState>? = null
    private val classifier = GestureClassifier(config)
    private var smoother = LandmarkSmoother(config)
    private var stateMachine = GestureStateMachine(config)
    private var processedOrientation = -1L
    private val pacer = FramePacer(config.maxFps)
    private val meter = CaptureMeter()
    private val rgba = RgbaInput()
    private val patches = TipPatchTracker()
    @Volatile var usePatches = CursorSettings.load(context).partialTracking
    private val pending = AtomicReference<TrackingFrame?>()
    private val replaced = AtomicLong()
    private var analyzed = 0L
    private var deliveredSequence = 0L
    private var lastFrameMs = -1L
    private var fpsWindowMs = 0L
    private var fpsCount = 0
    private var processedFps = 0f
    private var throttleSkips = 0L
    private val transformFactory = ImageProxyTransformFactory().apply {
        isUsingCropRect = true
        isUsingRotationDegrees = true
    }

    fun start() {
        worker.execute {
            try {
                if (closed.get()) return@execute
                if (VisionSession.plan.mode.usesHand) tracker = HandTracker(appContext, config)
                main.execute { if (!closed.get()) bindCamera() }
            } catch (error: Exception) {
                fail("Hand model could not start", error)
            } catch (error: LinkageError) {
                fail("Hand tracking native library could not load", error)
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(appContext)
        future.addListener({
            if (closed.get()) return@addListener
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                check(cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) { "No front-facing camera is available" }
                val resolution = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build()
                val previewUseCase = Preview.Builder().setResolutionSelector(resolution)
                    .setTargetRotation(rotation).build().also {
                    it.setSurfaceProvider(surfaceProvider)
                }
                val analysisUseCase = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution)
                    .setTargetRotation(rotation)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setOutputImageRotationEnabled(true)
                    .apply { Camera2Interop.Extender(this).setSessionCaptureCallback(meter) }
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().also { it.setAnalyzer(worker, ::analyze) }
                preview = previewUseCase
                analysis = analysisUseCase
                // A stable, service-owned viewport keeps headless analysis and UI preview aligned.
                val viewport = ViewPort.Builder(Rational(4, 3), rotation).setScaleType(ViewPort.FIT).build()
                val group = UseCaseGroup.Builder().setViewPort(viewport)
                    .addUseCase(previewUseCase).addUseCase(analysisUseCase).build()
                val camera = cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, group)
                cameraInfo = camera.cameraInfo
                orientation.set(CaptureOrientation(rotation, camera.cameraInfo.getSensorRotationDegrees(rotation), orientation.get().generation))
                val observer = Observer<CameraState> { state ->
                    if (!closed.get() && state.error != null) {
                        fail("Camera error ${state.error?.code}", state.error?.cause)
                    }
                }
                cameraState = camera.cameraInfo.cameraState
                cameraObserver = observer
                cameraState?.observe(owner, observer)
                onReady()
                Log.i(TAG, "Camera bound; session=$sessionGeneration; cap=${config.maxFps} FPS")
            } catch (error: Exception) {
                fail("Front camera could not start", error)
            }
        }, main)
    }

    fun attachPreview(provider: Preview.SurfaceProvider?) {
        if (closed.get()) return
        surfaceProvider = provider
        preview?.setSurfaceProvider(provider)
    }

    fun setRotation(updated: Int) {
        if (closed.get() || rotation == updated) return
        rotation = updated
        orientation.set(CaptureOrientation(updated, cameraInfo?.getSensorRotationDegrees(updated) ?: -1, orientation.get().generation + 1))
        preview?.targetRotation = updated
        analysis?.targetRotation = updated
    }

    private fun analyze(image: ImageProxy) {
        try {
            if (closed.get() || failed.get()) return
            val now = SystemClock.uptimeMillis()
            val start = SystemClock.elapsedRealtimeNanos()
            val sensor = image.imageInfo.timestamp
            val captureOrientation = orientation.get()
            val delay = meter.arrivalAt(sensor)?.let { (now - it).coerceAtLeast(0) }
            if (captureOrientation.imageRotation < 0 || image.imageInfo.rotationDegrees != 0 ||
                image.format != PixelFormat.RGBA_8888 || image.planes[0].pixelStride != 4 ||
                now <= lastFrameMs || (delay != null && delay > 150) || !pacer.accept(sensor)) {
                throttleSkips++
                return
            }
            val active = VisionSession.plan
            val mode = active.mode
            if (plan !== active) {
                if (config.compareGpu && plan?.mode?.usesHand != mode.usesHand) {
                    faceTracker?.close()
                    faceTracker = null
                }
                plan = active
                schedule = FaceSchedule()
                smoother = LandmarkSmoother(config)
                stateMachine = GestureStateMachine(config)
                patches.reset()
                if (!mode.usesFace) { faceTracker?.close(); faceTracker = null }
                if (!mode.usesHand) { tracker?.close(); tracker = null }
                fpsWindowMs = now
                fpsCount = 0
                faceCount = 0
                processedFps = 0f
                faceFps = 0f
            }
            if (now >= thermalAt) {
                hot = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
                thermalAt = now + 2000
            }
            if (hot && now - lastProcessed < 60) { throttleSkips++; return }
            lastProcessed = now
            lastFrameMs = now
            if (processedOrientation != captureOrientation.generation) {
                smoother = LandmarkSmoother(config)
                stateMachine = GestureStateMachine(config)
                patches.reset()
                processedOrientation = captureOrientation.generation
                // Let the new target rotation reach the processed image reader.
                return
            }
            val sourceTransform = transformFactory.getOutputTransform(image)
            val crop = image.cropRect
            val width = crop.width()
            val height = crop.height()
            val plane = image.planes[0]
            val pixels = rgba.pack(plane.buffer, plane.rowStride, crop.left, crop.top, width, height)
            val prepared = SystemClock.elapsedRealtimeNanos()
            // Both synchronous consumers borrow the same pixels before ImageProxy.close().
            val result = if (mode.usesHand) {
                val hand = tracker ?: HandTracker(appContext,config).also { tracker = it }
                hand.detect(pixels, width, height, now)
            } else HandResult(emptyList(),0f,null,"CPU",false)
            val face = if (mode.usesFace && !result.transitioning &&
                schedule.due(now,!mode.usesHand,hot,result.normalizedLandmarks.isNotEmpty())) {
                val model = faceTracker ?: FaceTracker(appContext,config.compareGpu && !mode.usesHand).also { faceTracker = it }
                model.detect(pixels,width,height,now).also {
                    if (it.count >= 0) {
                        schedule.cost(it.costMs + result.inferenceMs)
                        faceCount++
                    }
                }
            } else null
            val detected = SystemClock.elapsedRealtimeNanos()
            val normalized = if (result.transitioning) emptyList() else result.normalizedLandmarks
            val patch = if (mode.usesHand && usePatches && !result.transitioning) patches.update(pixels, width, height, now, normalized)
                else { patches.reset(); null }
            val complete = normalized.size == 21 && normalized.all { it.isFinite() && it.x in 0f..1f && it.y in 0f..1f }
            val geometry = if (complete) isotropicLandmarks(normalized, width, height) else emptyList()
            val raw = if (mode.usesHand) classifier.classify(geometry) else Gesture.NO_HAND
            val recognition = if (mode.usesHand) {
                stateMachine.update(classifier.classify(smoother.apply(geometry,now)),now)
            } else Recognition(Gesture.NO_HAND,dev.gestureos.recognition.RecognitionState.NO_HAND)
            val end = SystemClock.uptimeMillis()
            analyzed++
            if (mode.usesHand) fpsCount++
            if (end - fpsWindowMs >= 1000) {
                processedFps = fpsCount * 1000f / (end - fpsWindowMs)
                faceFps = faceCount * 1000f / (end - fpsWindowMs)
                faceCount = 0
                fpsWindowMs = end
                fpsCount = 0
            }
            val done = SystemClock.elapsedRealtimeNanos()
            val frame = TrackingFrame(normalized, sourceTransform, captureOrientation.imageRotation, width, height, raw,
                recognition, result.inferenceMs, (done - start) / 1_000_000f,
                processedFps, throttleSkips, now, sessionGeneration, captureOrientation.generation,
                captureOrientation.displayRotation, result.side, patch,
                if (mode.usesHand) result.delegate else faceTracker?.delegate?.name ?: "CPU",
                result.transitioning || faceTracker?.comparing == true,
                meter.fps, (prepared - start) / 1_000_000f, (done - detected) / 1_000_000f,
                maxOf(throttleSkips, meter.count - analyzed) + replaced.get(), delay, active, face, faceFps, analyzed)
            // At most one posted delivery. An overloaded UI never replays old gesture frames.
            if (pending.getAndSet(frame) == null) {
                main.execute {
                    val fresh = pending.getAndSet(null) ?: return@execute
                    if (!closed.get() && !failed.get() && fresh.plan === VisionSession.plan && orientation.get().generation == fresh.orientationGeneration) {
                        // A coalesced slot could have contained an eye closure, second face or hand loss.
                        val interrupted = fresh.sequence != deliveredSequence + 1
                        deliveredSequence = fresh.sequence
                        onFrame(if (interrupted && fresh.plan.mode.usesFace) {
                            fresh.copy(face = FaceSample(fresh.observedAtMs,null,-1))
                        } else fresh)
                    }
                }
            } else replaced.incrementAndGet()
        } catch (error: Exception) {
            fail("Frame processing failed", error)
        } catch (error: LinkageError) {
            fail("Native inference failed", error)
        } finally {
            image.close()
        }
    }

    private fun fail(message: String, error: Throwable?) {
        if (closed.get() || !failed.compareAndSet(false, true)) return
        Log.e(TAG, message, error)
        main.execute { if (!closed.get()) onError(error?.message?.let { "$message ($it)" } ?: message) }
    }

    /** Called on the main thread; queued cleanup runs after any in-flight detection. */
    override fun close() = close {}

    fun close(onReleased: () -> Unit) {
        if (!closed.compareAndSet(false, true)) return
        try {
            cameraObserver?.let { cameraState?.removeObserver(it) }
            analysis?.clearAnalyzer()
            preview?.setSurfaceProvider(null)
            val useCases = listOfNotNull(preview, analysis)
            if (useCases.isNotEmpty()) provider?.unbind(*useCases.toTypedArray())
        } catch (error: RuntimeException) {
            Log.w(TAG, "Camera cleanup failed", error)
        } finally {
            cameraObserver = null
            cameraState = null
            surfaceProvider = null
        }
        worker.execute {
            try {
                try { faceTracker?.close() } finally { tracker?.close() }
            } catch (error: Exception) {
                Log.w(TAG, "Tracker close failed", error)
            } finally {
                tracker = null
                main.execute(onReleased)
            }
        }
        worker.shutdown()
        Log.i(TAG, "Camera unbound; session=$sessionGeneration")
    }

    companion object { const val TAG = "GestureOS" }
}
