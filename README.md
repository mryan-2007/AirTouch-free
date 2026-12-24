# AirTouch

AirTouch **0.4.0** is a fork of [GestureControl](https://github.com/Git-Frk/GestureControl).
The [MIT license](LICENSE) and Franky George’s original copyright notice are preserved.

[Build and install](docs/BUILD_GUIDE.md) · [Architecture](docs/ARCHITECTURE.md) · [Calibration and winks](docs/PHASE_2.md) · [Phase 1 audit](docs/PHASE_1_REPORT.md) · [Roadmap](docs/DEVELOPMENT_ROADMAP.md)

AirTouch lets you control an Android tablet or phone with hand gestures or calibrated eye movements
picked up by its front camera. Upstream developed and tested the original app using a wall-mounted
Nokia T20, operated from around **60–90 cm** away.

You can move a cursor, pinch to tap, scroll, go Back or Home, and adjust media
volume. The app also includes a camera preview with hand landmarks, an in-app
cursor test area, and controls for tuning recognition and movement.

Built with **Kotlin, CameraX and MediaPipe**, with Android's AccessibilityService
handling system-wide actions. Tracking runs on-device, and camera frames stay in
memory. Background tracking uses a foreground service with a **Stop tracking**
notification.

## Personalize the cursor

Use **AirTouch · Menu → Hand Calibration** to adjust each axis or run the
guided exercise. Save separate settings in portrait and landscape. Practice
with the local targets first. **Hand Only** is the initial mode.

For optional wink clicks, complete **Eye Calibration**, verify your right eye,
then choose **Control Modes → Hand + Wink** and enable the in-app cursor.
**Combined** also accepts pinch. **Eye Preview** is a diagnostic view.
See [calibration, gesture safety and the device checklist](docs/PHASE_2.md).

For hands-free aiming, start the camera and choose **Eye Control Settings**.
Follow the dots on the display, save the fit, then test on new targets.
Select **Eye Control** and explicitly enable the desired cursor on Home.
The [gaze guide](docs/PHASE_3.md) covers Direct Gaze, Relative Eye Mouse,
right winks, drift correction and physical validation.

## Gestures

![Hand poses for pointing, pinching, two-finger scrolling, three-finger navigation, thumbs-up and thumbs-down](docs/images/gestures.png)

Start with one whole hand visible in even lighting. For scrolling and navigation, tuck
your thumb toward your palm and curl the unused fingers.

| Action | Gesture |
| --- | --- |
| Move the cursor | Point with a relaxed index finger. In relative mode, close a fist to reposition and point again. |
| Tap | Point at a target, then touch thumb tip to index tip and hold briefly. Release between taps. |
| Scroll | Extend index and middle fingers. Wait for **Scroll ready**, then move up, down, left or right. |
| Back | Extend index, middle and ring fingers. Wait for **Navigation ready**, then move left. |
| Home | Use the same three-finger pose, wait for readiness, then move upward. |
| Media volume | In gesture-volume mode, thumbs-up raises volume and thumbs-down lowers it. Hold for spaced repeats. |

Scrolling follows your hand's swipe direction. Moving upward usually reveals
content farther down a page. Close your hand briefly before each new navigation
attempt. A held pinch or navigation gesture performs one action.

## Device compatibility

The current build requires **Android 13 or later**, an **ARM64 or ARMv7 processor**,
and a working **front-facing camera**. Camera permission and manually enabled
accessibility access are needed for system-wide control.

Other compatible Android phones and tablets can use the setup steps below.
Upstream reported tests on the **Nokia T20 running Android 13**. AirTouch still needs its own device checks.
On a new device, check gesture recognition, cursor alignment in both orientations,
background tracking and the Stop action. Camera quality and processing speed may
require a different working distance or adjustments to the existing tuning controls.

## Build and install

For the debug APK, open [AirTouch Android](https://github.com/mryan-2007/AirTouch-free/actions/workflows/android.yml)
and choose a successful AirTouch run. Download **AirTouch-v0.4.0-debug.apk** from
**Artifacts** within seven days. See the [build guide](docs/BUILD_GUIDE.md) for
manual runs, local JDK 17 and SDK 35 setup, signature checks and installation.

## Try it on your device

1. Tap **Start camera** and grant camera access. Allow notifications so the
   background service's Stop action is easy to reach.
2. Try **Enable in-app cursor** and select a few targets to check pointing and
   pinching. The tuning controls let you adjust sensitivity, smoothing and timing.
3. For launcher and other-app control, open **Accessibility settings** from
   AirTouch. Under Downloaded/Installed apps, enable **AirTouch cursor control**
   and accept Android's prompt.
4. If Android shows **Restricted setting**, open **Settings → Apps → AirTouch → ⋮ →
   Allow restricted settings**, then return to Accessibility to enable the service.
5. Return to AirTouch and turn on **Enable system-wide cursor**. This also enables
   background tracking. Press Home and try pointing, pinching and scrolling.

System-wide control, the in-app cursor and gesture volume are mutually exclusive.
In-app cursor and volume actions require AirTouch to be visible. Control modes
start off on a cold launch. Rotation, screen lock and service
interruptions disarm system control, so enable it again when ready. Use **Stop
camera** in the app or **Stop tracking** in the notification to finish.

## Scope

Phase 3 adds experimental calibrated gaze pointing to the existing hand and wink controls. Drag and drop
and multi-touch are [future work](docs/DEVELOPMENT_ROADMAP.md). See the
[validation record and privacy review](docs/PHASE_1_REPORT.md) before testing.
