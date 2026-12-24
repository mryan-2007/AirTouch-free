# AirTouch 0.1.0 · Phase 1 report

**Status on 2026-12-24** — Pre-build tasks and all 200 standalone JVM tests
passed. The Android build is unverified. No APK was generated or signed here.
The local host is ARM64 Android running Termux without an installed Android SDK
or supported host Build Tools. The [build guide](BUILD_GUIDE.md) covers CI,
download, installation and the required device tests.

## Repository audit

The starting point was `be9d905` on both the fork and upstream. This is a
single-module Kotlin Android project with 42 production Kotlin files, eight XML
files, 18 JUnit test classes and two hand fixture sources. There is no
instrumentation suite. The original README reports Nokia T20 testing on Android
13 for upstream 0.6.2. That evidence does not validate this build.

The [architecture](ARCHITECTURE.md) follows the front-camera pipeline through
CPU hand tracking, smoothing, gesture confirmation, pointing, pinch selection,
two-finger scrolling, three-finger Back/Home and thumb-controlled media volume.
The preview, tuning dialogs, six-target practice area, optional background
tracking and system cursor remain. The system overlay is touch-through.
Gesture decisions, timing, permissions and emergency stops are preserved.

## Build review and corrections

| Area | Finding and decision |
| --- | --- |
| Identity | The README said GestureControl and the UI said GestureOS. The launcher, UI, notification, accessibility labels, overlay title and Gradle project now use AirTouch. Version name is 0.1.0. Code 13 follows upstream 12 to preserve update ordering with the same signer. Namespace and application ID stay `dev.gestureos`. |
| Toolchain | Java and Kotlin target JVM 17. Gradle 8.11.1, Build Tools 35.0.0 and JDK 17 match [AGP 8.9 requirements](https://developer.android.com/build/releases/agp-8-9-0-release-notes). Compile and target API 35, minimum API 33. Wrapper scripts and JAR are unchanged. The wrapper JAR and pinned distribution digest matched [Gradle checksums](https://gradle.org/release-checksums/). |
| Kotlin | 2.1.20 supports this Gradle version. AGP 8.9.2 exceeds the [fully tested Kotlin plugin range](https://kotlinlang.org/docs/gradle-configure-project.html) ending at 8.7.2. Keep the existing pair given the [successful upstream run](https://github.com/Git-Frk/GestureControl/actions/runs/43441811417) and local configuration results. Require fork CI before merge. |
| Camera and vision | CameraX 1.4.2 is unchanged. The ARM64 MediaPipe 0.10.21 native library had 4096-byte load alignment. Changed only Tasks Vision to 0.10.26.1. Its ARM64 library and CameraX libraries have 16384-byte alignment, and both ARM ABIs are present. This addresses a [16 KiB page compatibility issue](https://developer.android.com/guide/practices/page-sizes) on Android 15. Runtime inference on those devices still needs testing. |
| Assets | The existing Gradle task fetches the [versioned model bundle](https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task), verifies SHA-256 and registers it as an uncompressed asset. The bundle includes hand detection and landmark TFLite models. Added a license copy and APK checks for both assets. |
| CI | Replaced the single all-branch workflow's mixed output archive with manual, main-push and main-bound PR checks. The old workflow had no signature or model gate. The new one verifies before uploading the APK and separates failure diagnostics. Both expire after seven days. |
| Quality | No test or lint rule was weakened. Warnings still fail lint. The original OldTargetApi, GradleDependency and ChromeOsAbiSupport exclusions remain for the pinned ARM/API 35 project. |

The verified model digest is
`fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1`.
The installer requires no runtime model download. Clean builds need network
access. Dependency pins and model checks give consistent inputs. Fresh debug
keys can change the signed bytes between runs.

## Privacy and permissions

The review covered app code, accessibility XML, backup exclusions, resolved
dependencies, library manifests and the MediaPipe/DataTransport classes.

| Permission or gate | Purpose and audit result |
| --- | --- |
| CAMERA | Explicit runtime grant for front-camera preview and local inference. Camera start requires visible UI. No microphone access. |
| FOREGROUND_SERVICE | Allows the ongoing service that owns tracking. |
| FOREGROUND_SERVICE_CAMERA | Authorizes the camera service type on newer Android versions. Camera permission is still required. |
| POST_NOTIFICATIONS | Requested so the foreground notification and Stop action are accessible. If denied, Android can hide it from the drawer. The app warns the user. Stop remains available in the app and via [Android’s active-app controls](https://developer.android.com/develop/ui/compose/notifications/notification-permission). |
| MODIFY_AUDIO_SETTINGS | Supports existing media-stream adjustments. No audio recording or notification policy access. |
| INTERNET and ACCESS_NETWORK_STATE | Both are removed during manifest merge. The transport libraries otherwise request them. The APK verifier rejects unexpected permissions. |
| dev.gestureos.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION | AndroidX Core's signature-level permission for private receiver compatibility. No runtime prompt. |
| BIND_ACCESSIBILITY_SERVICE | Protects the exported service binding. The user must enable accessibility and separately activate system control. The service can inject gestures and perform global actions. Window content retrieval is false and the event handler ignores events. |
| DUMP and BIND_JOB_SERVICE | These restrict callers of the AndroidX profile receiver and DataTransport job service respectively. The app does not request these privileges. |

All five directly requested Android permissions serve existing features.
No additional grant was removed. The camera service is private and the
accessibility overlay needs no general draw-over-other-apps permission.

- **Footage and storage.** No recording, frame persistence, screenshot or
  screen-text reading path was found. CameraX uses preview and analysis.
  The transitive camera-video library is unused by app capture code. Images
  are transient. Only derived tracking state reaches observers. Preferences
  hold tuning and prompt state. Backup is disabled and extraction rules
  exclude app data.
- **Networking and analytics.** No ads, app analytics SDK, external upload
  code or runtime internet requirement was found. Firebase encoder libraries
  are transitive serialization dependencies. [MediaPipe Tasks](https://developers.google.com/edge/mediapipe/solutions/privacy)
  contains its own usage and performance logging. Its Android implementation
  creates events for DataTransport. This change removes the transport backend
  discovery service. In transport-runtime 3.1.0 the scheduler rejects a
  missing backend before persisting new events. Local metrics code remains
  and may log warnings. The manifest also denies network access. No live
  network capture or device storage inspection was performed.
- **Local diagnostics.** Logcat can contain gestures, cursor positions, volume,
  latency, thermal state, errors and debug pose measurements. Treat logs as
  sensitive. There is no app code to transmit them. Screen lock or disarming
  the cursor does not guarantee background capture has ended. Use Stop.

## Dependencies and notices

The [MIT license](../LICENSE) and original copyright © 2026 Franky George
are unchanged and copied into generated APK assets. The Gradle scripts keep
their existing Apache notices. Kotlin, AndroidX Core 1.15.0, Activity 1.10.1,
Lifecycle 2.8.7, CameraX and MediaPipe Tasks use Apache 2.0. JUnit 4.13.2 is
test-only under EPL 1.0. The upstream [hand tracking model card](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20Hand%20Tracking%20%28Lite_Full%29%20with%20Fairness%20Oct%202021.pdf)
describes Apache 2.0 licensing. Track the exact bundle's redistribution
terms, [MediaPipe terms](https://developers.google.com/edge/mediapipe/legal/tos)
and transitive notices separately before public release. The app MIT license
does not relicense dependencies.

## Validation record

| Check | Result |
| --- | --- |
| `./gradlew --no-daemon assembleDebug test lint` | Initially no Java. Retried using temporary Termux OpenJDK 17.0.21.1. Gradle configured the project, then failed resolving `:app:compileDebugJavaWithJavac` with `SDK location not found`. Android compilation, Gradle test tasks and Android lint did not run. |
| `./gradlew --no-daemon :app:preBuild :app:dependencies --configuration debugRuntimeClasspath` | Passed. Model was downloaded by Gradle, its checksum matched, generated license matched the original byte for byte and the dependency report showed no unresolved entries. |
| Existing JVM tests | Compiled all platform-independent sources and test fixtures with Kotlin 2.1.20 targeting JVM 17, then ran JUnitCore 4.13.2 across 18 test classes. **200 passed, zero failures**. This covers gesture logic, filtering, mapping, motion, mode policy, dispatch, lifecycle and volume. |
| Camera adapter compilation | Compiled CameraSession, HandTracker and PreviewProjection separately with Android 35 public API stubs and CameraX and MediaPipe artifacts. Passed. No native execution. |
| Manifest and package checks | A standalone AGP merger run with 46 dependency manifests passed the permission and backend checks. ZIP fixtures with real model and native inputs passed. Negative cases rejected network access, backend registration, old native alignment, model compression and changed model bytes. |
| Repository checks | actionlint 1.7.12, shell syntax, XML parsing, string references, wrapper integrity and Git whitespace checks passed. |
| Outstanding | Hosted workflow, APK creation, signature, actual package contents, Android lint, installation, offline first launch and physical-device regression tests remain unverified. No release signing is configured. |

## Changed files and next decision

- `app/build.gradle.kts`, `settings.gradle.kts`, `app/src/main/AndroidManifest.xml`,
  `app/src/main/res/values/strings.xml` and
  `app/src/main/java/dev/gestureos/accessibility/GestureAccessibilityService.kt`
  cover the dependency, licensing, identity and metrics changes.
- `.github/workflows/android.yml` and `scripts/verify_apk.py` provide CI and
  artifact validation.
- `README.md`, `AGENTS.md`, this report, [architecture](ARCHITECTURE.md),
  [build guide](BUILD_GUIDE.md) and [roadmap](DEVELOPMENT_ROADMAP.md)
  document operation and future integration points.

The branch is ready for review. Require a successful AirTouch CI run and
device smoke tests before declaring the foundation ready for Phase 2.
No eye tracking, hybrid control or other new gestures were implemented.
