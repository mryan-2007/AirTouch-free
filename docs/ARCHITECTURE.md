# AirTouch architecture

AirTouch has one Android application module, `:app`. Kotlin sources live under
`app/src/main/java/dev/gestureos`. The package, application ID, preference keys
and service action names remain compatible with upstream. Views use XML and
View Binding. The activity and both services share one process.

## From camera start to an action

1. **MainActivity** handles camera and notification prompts, permission settings,
   tuning dialogs and the three mutually exclusive modes. It starts the camera
   foreground service from the visible UI. Binding attaches a preview without
   creating another camera. Modes start off and are never persisted.
2. **TrackingService** owns the CameraX lifecycle and an ongoing notification
   with an immutable Stop action. `TrackingLifecycle` guards transitions between
   stopped, starting, running, stopping and error. A generation changes on start
   and stop to reject late callbacks. The watchdog checks permission, visibility
   and a 10-second stall limit. The service is non-sticky.
3. **CameraSession** binds front-camera preview and analysis in one viewport,
   preferring 640 × 480 and 4:3. A single worker keeps only the latest image and
   uses sensor timestamps to pace inference at up to 24 FPS by default. CameraX
   provides upright RGBA images. The worker borrows a direct plane or packs a
   crop into reusable storage. It closes each image proxy even on failure.
4. **HandTracker** loads `hand_landmarker.task` from APK assets, uses MediaPipe
   VIDEO mode and returns up to one set of 21 landmarks. It defaults to CPU
   and optionally compares delegates sequentially. VIDEO denotes timestamped
   inference with temporal tracking. There is no recorder. The worker closes
   each MediaPipe image after synchronous processing. Optional local matching
   retains two small reference patches during a brief interruption. A single
   pending frame slot bounds delivery to the main thread.
5. **FaceTracker** is created on demand in the same worker. One upright frame
   supplies both synchronous consumers before closing. Eye Preview and Eye Control release
   the hand model. Hand Only closes the face model. A fresh vision plan
   invalidates frames queued under the previous mode.
6. **TrackingStore** publishes status and the latest `TrackingFrame` through
   LiveData. A frame contains landmarks, transforms, timing, rotation, generation
   and gesture results. Neither raw image bytes nor a video stream enter the store.
   Stop clears the frame. UI and accessibility consumers reject stale observations.

## Recognition and interaction

| Path | Behavior |
| --- | --- |
| `recognition/` | Scale vertical coordinates to the same units as horizontal and depth. Check finite joints, bone lengths, finger angles, reach and thumb clearance. Classify palm, fist, thumbs up/down, unknown or absent. Exponential smoothing, a hold and cooldown stabilize confirmations. |
| `cursor/` | Separate pointer state from permission to act. Filter index movement with One Euro and map absolute position or integrate relative travel. Measure pinch distance in palm widths. Arm on a sustained point, freeze the aim during approach, debounce and confirm once, then require release and cooldown. |
| `face/` | Compute eyelid ratios, blink evidence, iris position and head orientation. Fit per-eye thresholds. Arbitrate the independent wink state machine against pinch and motion before either practice or system dispatch. |
| `gaze/` | Validate binocular geometry, collect per-target medians, fit and validate a ridge model and move a direct or relative cursor. A separate guard supplies a recent stable aim to the existing wink engine. |
| `ui/` | `PreviewProjection` maps CameraX transforms to the preview. `LandmarkOverlay` draws the hand and optional eyes. `CursorUiController` limits selections to six local targets or eight precision targets in `CursorTestArea`. `ControlStudio` hosts settings and calibration below the fixed camera preview. Gaze fitting and scoring temporarily cover the usable display. |
| `volume/` | Require fresh raw and confirmed thumb agreement. Rate-limit steps and reversals. Read back the actual music-stream volume, respecting device policy and fixed volume. |
| `motion/` | Confirm a stable two- or three-finger pose with tucked thumb. Filter palm travel. Two fingers select directional swipes. Three fingers left/up request Back/Home with timing, neutral and cooldown checks. |
| `interaction/` | `InteractionModePolicy` enforces exclusive ownership and prerequisites. Leaving the activity disables volume and local cursor actions. System mode requires a connected accessibility service and also enables background camera tracking. |

Recognition and volume preferences share `recognition`. Cursor and motion use
`cursor` and `motion`. Tuning can interrupt tracking or disarm actions.
Stopping system control alone can leave background tracking enabled.
**Stop camera** or **Stop tracking** ends capture.

## System-wide boundary

Android binds `GestureAccessibilityService` only after the user enables it.
Connection alone never arms control. The service ignores accessibility events
and cannot retrieve window content. It draws `SystemCursorOverlay` as a
non-focusable, touch-through accessibility window. `PointerTracker` mirrors
the upright fingertip once. `DisplayArea` maps the resulting aim into the
usable default display, excluding system bars and cutouts. Palm motion uses
`DisplayCursorMapper.mapMotion` independently. Both cursor views use
`PointerDraw` to interpolate on display frames. Only measured input can act.
Eye Control feeds calibrated screen fractions directly to the shared renderer
and action reservation. Its activation, tracking and expiry do not consult hand
state. Eye Preview has no action path. See [Phase 3](PHASE_3.md) for the
coordinate audit, fitting and gaze checks, and [Phase 2](PHASE_2.md) for hand and wink settings.

`SystemInteractionEngine` arbitrates pinch and motion using `SystemCursorEngine`
and `MotionStateMachine`. `DispatchGuard` reserves one in-flight action.
The service uses `dispatchGesture` for a tap, two timed tap strokes, a held press or a swipe and
`performGlobalAction` for Back/Home. It checks the session, display, permissions
and lock state. Lost tracking cancels pending interaction. Lock, rotation,
interruption or failed dispatch can disarm the mode. A callback cannot generate
a new action or revive an invalidated request.

For integration boundaries and proposed experiments see the
[roadmap](DEVELOPMENT_ROADMAP.md). See the [audit](PHASE_1_REPORT.md) for
permissions, logs, dependency behavior and validation limits.
