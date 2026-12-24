# AirTouch development roadmap

## Phase 1 acceptance

Before starting feature work, obtain a successful CI build, inspect the
signed APK and complete the [device checks](BUILD_GUIDE.md#test-procedure).
Record Android 13 and Android 15 behavior, including offline first launch,
background Stop, cursor accuracy and gesture regressions. Measure frame rate,
latency, battery use and heat at both 60 and 90 cm. Keep that baseline for
future comparisons.

## Phase 2 evaluation

The [calibration and wink implementation](PHASE_2.md) needs physical acceptance
on Android 15. Collect per-mode timing summaries, misses and unintended actions
with ordinary blinks, glasses, head movement and mixed gestures. Include
battery and thermal checks on a sustained run. Keep images out of test reports.

## Phase 3 evaluation

Run the [gaze acceptance exercise](PHASE_3.md) at normal phone distance in
each orientation. Compare direct and relative targeting with and without
glasses and after sustained use. Record held-out errors, false activations,
jitter, recovery and CPU/GPU timings. Prioritize corrections supported by
these measurements. Check drift across sessions before considering a longer
calibration lifetime or less conservative action thresholds.

Drag and drop, multi-touch and other gestures remain separate future work.
