# AirTouch development roadmap

## Phase 1 acceptance

Before starting feature work, obtain a successful CI build, inspect the
signed APK and complete the [device checks](BUILD_GUIDE.md#test-procedure).
Record Android 13 and Android 15 behavior, including offline first launch,
background Stop, cursor accuracy and gesture regressions. Measure frame rate,
latency, battery use and heat at both 60 and 90 cm. Keep that baseline for
future comparisons.

## Proposed eye tracking experiments

1. Evaluate an offline face and eye model with redistribution terms, local
   processing and measured ARM costs. Integrate an optional tracker alongside
   `HandTracker` behind `CameraSession`. Reuse the same upright, cropped
   frame, owner and time base. Preserve hand-only performance when disabled.
2. Keep the output separate from hand landmarks. Carry eye visibility,
   left/right identity, confidence, timestamp, rotation and session generation.
   Test anatomical left and right against front-camera mirroring. Reject
   occlusion, stale frames and uncertain tracking.
3. Prototype personalized gaze calibration in the local test area. Evaluate
   per-user error and drift by orientation. Store only necessary derived
   calibration values locally, with explicit reset and deletion controls.
4. Validate independent eye closures and deliberate right-eye winks against
   ordinary blinks, looking away and tracking loss. Measure false activations
   and fatigue before considering any system action.

## Proposed hybrid control

Keep one selected mode in `InteractionModePolicy`. Define explicit ownership
of aiming and confirmation before feeding the existing cursor filters and
`SystemInteractionEngine`. Require fresh observations on the same display and
session, cancel on ambiguous input, and prevent duplicate actions. Keep
`GestureAccessibilityService` as the sole system dispatcher. Exercise conflicting
inputs, delays and disarming with deterministic unit tests and the local test
area before testing system-wide.

Evaluate drag and drop, multi-touch and additional gestures separately.
Each needs cancellation and release tests, a deliberate way to exit,
and device measurements of CPU load, battery drain and thermal throttling.
None of these extensions is implemented in Phase 1.
