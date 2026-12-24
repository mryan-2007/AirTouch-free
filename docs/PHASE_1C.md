# AirTouch 0.2.0 hand control

## Start with a supported elbow

1. Choose **Tune recognition → Balanced** (24 FPS cap). Leave GPU comparison off for the first run.
2. Choose **Tune cursor → Balanced**, relaxed pointing and **Relative mouse**. Leave experimental partial tracking off initially. Apply and re-enable the local test cursor. Changing cursor settings disarms actions and keeps the camera session. Recognition settings restart capture.
3. Rest your elbow and point with a slightly bent index. Move slowly to aim and faster to cover distance. Close a fist, move back to a comfortable position, then point again. The fist hides the pointer and preserves the relative position. The first new point sets the movement baseline.
4. Hold a released point for 200 ms. Pinch and hold for 280 ms to select. Open for at least 150 ms and point again. The cooldown is 450 ms. Start with the six local buttons before enabling system actions.
5. For absolute pointing, clear **Relative mouse**. Set the four region edges around your comfortable range in the mirrored preview. Adjust the horizontal and vertical gains separately. At Balanced gain 1.65, the central 70% region maps the full screen into about 42% of each image axis. The rectangle shows the effective travel. Lower gains retain extra precision near the center while reaching both edges.
6. Choose **Precision** for small targets or **Fast** for less travel. These change pointer response independently of the camera profile and click settings. Move smoothing right for a steadier aim or reduce the dead zone for very slow travel. Use **Reset defaults** in each tuning dialog to restore that group.

## Why the old cursor disappeared

The 0.1.0 Android 15 readings of 104, 114, 130 and 140 ms are user observations. Four readings cannot apportion delay between capture, inference, scheduling and drawing. The source shows several independent causes of poor response.

| Previous path | Change in 0.2.0 |
| --- | --- |
| The CameraX worker already used KEEP_ONLY_LATEST. An 83 ms minimum interval at the 12 FPS default can admit only every third frame of an ideal 30 FPS stream. Completed results could queue on the main thread. | Sensor-time deadlines preserve fractional rates. Battery Saver, Balanced and High Performance set 12, 24 and 30 FPS caps. One pending result can replace another before delivery. |
| Each accepted image went through bitmap conversion, crop and rotation before synchronous inference. | CameraX converts and rotates to upright RGBA. The worker borrows or repacks rows and closes image resources in order. No app-side per-frame bitmap chain. CameraX conversion itself still costs time. |
| Any landmark outside the image or unavailable preview transform could cancel the cursor. The overlay could still draw a recognized hand. A strict 155° index, folded remaining fingers and thumb rule gated pointing. | Preview projection only aligns the drawing. The pointer uses upright landmark 8, the shape of 5–8, isotropic 3D angles and hand scale. Relaxed mode allows a free thumb and bent joints. A clearly extended middle finger reserves other gestures. Strict mode is available. |
| The click state machine also controlled pointer visibility. A momentary pose change canceled the filter and aim. The 85 ms exponential filter and speed bound delayed large moves. | A separate pointer state machine, per-axis One Euro filter, adaptive dead zone and bounded recovery keep aim independent of click confirmation. A short history locks a nearby pre-pinch aim. The old filter remains for palm motion and comparison tests. |

The default detection, presence and tracking thresholds remain 0.5. MediaPipe can genuinely lose a cropped hand. There is no reliable per-joint visibility score here. Normalized bounds and geometry are conservative proxies. They cannot detect every occlusion or establish identity.

## Processing and safety

- One camera owner and one inference worker use synchronous MediaPipe VIDEO tracking. LIVE_STREAM could drop busy inputs and would require asynchronous image ownership and callback coordination. VIDEO keeps lifetime bounded and allows the optional matcher to use the same frame. See [MediaPipe hand tracking](https://ai.google.dev/edge/mediapipe/solutions/vision/hand_landmarker/android) and [CameraX analysis](https://developer.android.com/reference/androidx/camera/core/ImageAnalysis).
- The optional startup trial pauses actions. Keep one hand visible. Each delegate gets four warm-up attempts, then 15 hand-present samples within 90 attempts. GPU must beat the CPU median by over 10% to stay active. The two instances run sequentially. A failed GPU start, handled GPU inference error or incomplete comparison returns to CPU. This tests inference cost only. Verify battery, sustained performance and end-to-end response separately.
- Out-of-order frames, results more than 350 ms old, rotation changes, wrist jumps and confident handedness changes cannot carry over an armed click. HOLD covers no hand, an unsupported pose, unreliable geometry, delay or a rejected jump. A closed fist is DISENGAGED. The watchdog does not generate actions.
- On an explicit miss, TEMPORARY_LOSS immediately cancels action recognition. The first 150 ms may bridge motion or hold. Then aim freezes until 400 ms, followed by LOST and filter reset. The timers are configurable. The no-frame watchdog allows for intentionally low FPS caps. RECOVERING requires fresh observations over at least 80 ms, and large absolute offsets close in bounded steps. Relative mode resets the movement anchor. A new released point must arm a pinch.
- A cropped hand with a plausible index chain can move an already engaged pointer (INDEX). This is independent of experimental patch matching. Only complete, fresh hand observations (HAND) may initiate actions. Taps use palm-normalized 3D distances, 0.30 entry and 0.45 release by default. Scroll and navigation keep their own pose, movement and neutral checks. Volume uses raw and confirmed full-hand gestures in a separate mode. No fallback data feeds these actions.
- Optional PATCH uses two small green-channel windows at the tip and distal joint. It compares 9 × 9 patches within ±12 pixels of the last real observation for up to 150 ms. Gradient quality, match ambiguity, reverse matching, displacement agreement, stationary background and continuity checks reject weak estimates. It never reseeds from its own output. This avoids an additional optical-flow library and a pyramid of full frames. It handles less motion and deformation than pyramidal Lucas–Kanade. A moving background can still fool both patches. Flat skin, edge cropping or fast motion may cause an immediate hold. Isolated fingertip tracking has not been demonstrated.
- No new network permissions, services or model downloads at runtime. Camera data remains in volatile memory. The diagnostic copy action writes only named numerical fields to the Android clipboard on request.

## Repeatable comparison

Run the full [build and tests](BUILD_GUIDE.md) or isolate the comparison on an Android build host.

```sh
./gradlew --no-daemon :app:testDebugUnitTest --tests 'dev.gestureos.cursor.PointerTrackerTest.compareStationaryNoiseAndFastRampAt30Hz' --info
```

The test feeds both filters identical normalized x coordinates before screen gain. It uses 300 samples at 30 Hz centered on 0.5 with sinusoidal noise of amplitude 0.006 and phase step 1.7 radians, then 21 samples advancing 0.02 per frame. Smaller errors are better. These local JVM results describe this signal only.

| Normalized error | Previous filter | Balanced One Euro |
| --- | ---: | ---: |
| Stationary RMS | 0.00107200 | 0.00021099 |
| Moving mean absolute error | 0.03558366 | 0.01148036 |

Neither result measures physical jitter, recognition rate, CPU load or display latency. Gain and tracking errors affect real movement.

## Android 15 comparison checklist

- Record previous tuning before switching builds. Both APKs use `dev.gestureos`. See [signing and installation](BUILD_GUIDE.md#install-on-a-test-device). Keep both files.
- Start offline with notifications enabled. Verify alignment and mirroring in portrait and landscape. Try both hands, a bent index and a relaxed thumb. Reach every corner without moving the elbow. Check slow lines, fast reversals and clutching.
- Enable **Developer diagnostics**. After warm-up, reset counters. Repeat the same 60-second stationary, travel and pinch sequence with the same lighting, distance and orientation for each profile. Copy each summary and separately note the active delegate and profile. Check heat and battery again after sustained use. Compare CPU with the optional trial. The goals are 24–30 inference FPS where supported, median under 70 ms and p95 under 100 ms. They require device measurements.
- Compare partial tracking off and on. Crop a pinky, then obscure the fingertip briefly and for over 400 ms. Try a second hand and a textured moving background. Verify hold, hide and recovery. Interrupt a pinch and navigation attempt. Check that neither fires on return and that a long pinch selects once.
- Confirm two-finger scroll, three-finger Back/Home and separate volume gestures on safe screens. Verify disarming on lock and rotation, notification Stop and in-app Stop. Never test on a purchase or destructive action.

Camera FPS comes from capture callbacks. Inference FPS counts completed analyses. Draw FPS counts visible pointer draws, including interpolation. Drops estimate captures without analysis plus replaced deliveries, including intentional throttling. Delivery estimates capture callback to analyzer entry when timestamps match. Pack time excludes CameraX conversion and rotation. Gesture time includes the matching and recognition work plus active pointer processing. Draw latency is analyzer entry to first cursor draw, including a possible intermediate position. It excludes exposure, CameraX preprocessing and display scanout. The old analyzer included bitmap preparation, so the timing boundaries differ. Median and p95 use up to 240 recent draws. Losses count interruptions of usable tracking. Recovery is the latest time to regain action eligibility. A value of −1 denotes an unavailable timing.
