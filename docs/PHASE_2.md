# AirTouch 0.3.0 calibration and wink controls

This branch builds on the tested 0.2.0 revision `6151d36`. Start in **Hand Only**. Use the local test area before enabling Android accessibility actions. The top bar and notification can stop tracking. Input selection and action activation are separate. The four input modes apply to aiming and selection. Media volume remains a separate, foreground hand-gesture mode.

## Set up your hand

1. Start the camera. Choose **AirTouch · Menu → Hand Calibration**. The preview and test area stay attached. Opening this editor selects Hand Only and disarms input.
2. Rest your elbow and point within the image. Drag the region in the preview or drag its bottom right handle to resize. The outer box sets the camera range. The inner box shows effective absolute travel. The width, height and two center sliders also adjust the region.
3. Start with **Fast and Precise** for relative movement. It uses X 2.0, Y 1.85, low-speed gain 55%, acceleration 2.7, minimum cutoff 0.85 Hz and a 0.18% stationary dead zone. Use a fist to clutch. Use the guided fit for absolute movement. Choose **Custom** to reload the last saved profile.
4. The offset sliders move the neutral point on each axis in absolute mode. In relative mode they set the initial mouse position. Region size controls relative gain. Repositioning the region has no effect on displacement. Adjust smoothing, stationary stabilization, edge compensation and click history separately. The advanced dialog includes filter constants, pointing strictness, partial tracking, timing and pinch thresholds.
5. Save explicitly. Portrait and landscape each have an active profile. Repeat in the other orientation. Export a draft to a local text file to keep additional profiles. Import loads a draft with range validation. These files contain versioned numeric and enumerated hand settings only. Choose on-device storage in the system picker.

### Guided exercise

Choose **Guided calibration**. Capture your resting point and each comfortable extreme with the other hand. Each accepted target needs at least seven stable observations over 250 ms. Missing, jumping, stale and out-of-order samples break the window. Each direction needs at least 4.5% travel in the camera image. The fit uses median positions, computes independent gains, aligns the resting point and checks all four corners and center. Two additional targets at (25%, 70%) and (73%, 28%) are held out of fitting. Their normalized distance error must be at most 9.5% for acceptance. Each corner allows 16%. Use the error readout to repeat a failed target or go back one step. Finish by pinching within 7.5% of the small center target. Only **Save fitted calibration** replaces the active profile.

## Set up your eyes

Choose **Eye Calibration** and start the exercise. Face the camera, use even lighting and wear your usual glasses. Adjust the light if reflections cover either pupil. Enable the eye overlay for visual confirmation. Follow the prompts for open eyes, three blinks, five right then five left winks, one sustained closure per side, normal horizontal movement and a final right-eye test. Close one eye for about a third of a second for each short wink. Fully reopen between attempts. Confirm R rises for your own right eye before saving. Cyan marks anatomical right and yellow marks left. Delete or repeat calibration from the same page.

Only per-eye open and closed ratios, blendshape ranges, minimum duration and a neutral brow level persist in private app settings. No facial images or sequences are written. The eye chart is a magnified iris displacement relative to eyelid corners. It cannot estimate screen gaze.

| Mode | Behavior |
| --- | --- |
| Hand Only | Hand model only. Existing pinch, scrolling and navigation remain available. |
| Hand + Wink | Point with one finger, hold the aim steady, wink right and reopen. Pinch selection is disabled. |
| Combined | The same aim accepts either pinch or wink. Conflicting inputs cancel. |
| Eye Preview | Face model only, no cursor or actions. Inspect lids, iris chart and head orientation. |

Select the mode explicitly, then enable the in-app cursor. Confirm a single selection at the desired target. Navigation, long press and double tap are shown as practice feedback locally. They require separately enabled system control to affect other applications. Missing or ambiguous face data can also suppress hand actions in the two hybrid modes. Return to Hand Only for use without a reliable face.

### Gesture mapping

Only right wink to tap is initially enabled in wink modes. Gesture Mapping can enable two right winks for double tap, sustained right for long press, left wink for Back, sustained left for Home, bilateral closure for two seconds to pause, and raised brows for half a second to resume. To resume manually toggle the cursor off and on. Maintain a valid pointing hand during eye shortcuts.

The observed blink and wink durations set the initial minimum between 180 and 250 ms. Manual timing is available. Default long closure, second wink window and cooldown are 800, 550 and 400 ms. Each wink needs confirmed open eyes first, at least three closed samples, independent geometry and expression agreement, a consistently open opposite eye and a fresh reopening. Short or ambiguous closures cancel. Sustained gestures never also fire a single. With double wink enabled a single waits for the window and another observed open sample. Without it the decision can occur on the reopening sample. No timer dispatches a tap.

## Coordinate and safety audit

CameraX supplies an upright cropped RGBA plane. The worker borrows tight storage or packs rows. MediaPipe receives unmirrored pixels. The preview transform handles its own mirror and letterboxing. The control path mirrors normalized X once, after validating geometry in consistent units. The eye side convention follows [MediaPipe FaceLandmarkerResult](https://github.com/google-ai-edge/mediapipe/blob/master/mediapipe/tasks/java/com/google/mediapipe/tasks/vision/facelandmarker/FaceLandmarkerResult.java).

The previous filter accumulated travel outside the effective absolute region, the aim history could pull an edge back inside, and the overlay ring could be clipped. The audit found no second mirror or density conversion in dispatch. The updated mapping bounds the input before the single One Euro filter. Normalized position is split around the calibrated neutral point. A monotonic cubic reduces center gain without changing endpoints. Velocity acceleration is confined to relative movement. Edge saturation drops filter lag per axis. Absolute movement resumes upon re-entering the active span. The region cannot intentionally cover positions beyond the camera image.

DisplayArea converts once to physical pixels on the usable display, with the last addressable pixel inside system bars and cutouts. The overlay subtracts its screen origin. Only the ring shifts inward at an edge. The dot marks the gesture coordinate. Interpolation runs during movement. Actions use the locked point and bypass interpolation. Short pre-pinch history protects the last stable point and preserves saturated axes. Pinch uses the existing normalized hysteresis, debounce, release and cooldown.

The pre-wink aim must be recent and steady. A large pointer departure, discontinuous head pose, two detected faces, unreliable hand, late observation, skipped UI delivery or plan change cancels pending recognition. A second face result slot is solely an ambiguity check. Continuity checks are geometric and do not identify people. Fast movement, partial occlusion, downward gaze, squints, low light and glasses can still cause misses or false classifications. Practice first. Never use unvalidated actions for purchases or destructive operations.

## Model and scheduling

The existing Tasks Vision 0.10.26.1 library loads the [official float16 Face Landmarker bundle](https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task). The verified SHA-256 is `64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff`. See the [MediaPipe reference](https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker). Gradle verifies both models and CI compares both uncompressed APK assets with prepared inputs.

One latest-frame CameraX worker runs synchronous VIDEO inference. Hands run first when enabled. Face inference uses CPU, a separate deadline and the same pixel storage. This avoids concurrent frame ownership and duplicate camera sessions. It adds work on sampled frames. Face checks back off under load, inactivity or severe thermal pressure. Slow sampling can intentionally prevent recognition. The optional hand delegate trial remains independent. No new runtime privilege, network dependency or recording path is required.

## Physical acceptance and timing

- Record existing settings before replacing a debug build. The application ID is unchanged and the hosted debug key can change. See the [build guide](BUILD_GUIDE.md).
- Start offline. In portrait and landscape check elbow-resting reach, all corners and edges, quick reversals, slow fine movements and each hand. Export, restore and restart. Interrupt a wizard and verify the saved profile survives.
- Try 20 pinches and 20 single winks on local targets. Count misses, duplicates and unintended selections separately. Test natural and asynchronous blinks, reading downward, glare, head turns, a second person, hand loss and covering the camera. Test simultaneous inputs, mode changes, clutching and long closure cancellation.
- Only then try system taps and optional shortcuts on a harmless screen. Check the exact hotspot, pause and manual resume, lock, rotation, two-finger scroll, three-finger navigation, media volume and both Stop actions.
- Use the same phone position and lighting across Hand Only, Eye Preview, Hand + Wink and Combined. After warm-up reset Diagnostics and repeat 60 seconds of movement and selection per mode. Compare hand and face rates, model median and p95, drops and analysis-to-first-draw median and p95. Eye Preview has no pointer draw samples. Check sustained heat and battery separately.
- Percentiles use up to 240 recent samples. A negative timing indicates missing data. Capture, conversion before analyzer entry and display scanout are outside the draw interval. Switching modes snapshots previous numerical summaries for this camera session. Clipboard export contains current numeric metrics only.

Synthetic tests validate mathematical behavior and arbitration. Physical accuracy, on-device latency changes, glasses support, thermals and battery life require device measurements. Evaluate gaze mapping separately in Phase 3.

### Synthetic edge check

`PrecisionTest.compareReentryFromBeyondTheRegionAt30Hz` holds normalized X at 0.90 for 20 samples with the right control edge at 0.80, then moves to 0.79. Filtering before remapping took two additional sample intervals to leave saturation. Bounded mapping followed by filtering moved inward on the first re-entry sample. This is a deterministic filter comparison on one signal. It excludes capture, inference and drawing.
