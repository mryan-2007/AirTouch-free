# Build, install and validate AirTouch 0.4.0

## GitHub Actions

The single [AirTouch Android workflow](https://github.com/mryan-2007/AirTouch-free/actions/workflows/android.yml)
runs on pushes to `main`, pull requests targeting `main` and manual dispatch.
On a fork, enable Actions if disabled. A pull request can check the branch
before merge. GitHub exposes **Run workflow** once the dispatch workflow is on
the default branch.

1. Open **Actions → AirTouch Android → Run workflow**, select the branch and
   run it, or open the run for the relevant commit.
2. Check that the run succeeded and that its commit is the intended revision.
   Sign in and download **AirTouch-v0.4.0-debug.apk** from **Artifacts** within
   seven days. The workflow uploads the APK directly. Compare its SHA-256 with
   the job summary using `sha256sum AirTouch-v0.4.0-debug.apk` on Linux or
   `shasum -a 256 AirTouch-v0.4.0-debug.apk` on macOS.
3. If a check fails, inspect the failed step and **android-diagnostics**.
   The archive includes available Gradle and verification logs, test XML,
   reports and manifest merger logs. Early setup failures may have only the
   Actions log. Failed checks block APK publication.

CI uses a standard GitHub-hosted Ubuntu 24.04 runner, read-only repository
contents, SHA-pinned actions, the Gradle wrapper and basic GitHub caching.
It needs no signing secret, API key or paid service.

## Local build

Use Linux x86-64 or macOS with JDK 17, the Android SDK command-line tools,
platform 35, Build Tools 35.0.0 and platform-tools. Use Python 3.9+ for the
APK verifier. Run the commands from the repository root. A phone running
Termux lacks the supported host SDK tools by default.

On macOS with Miniforge or Miniconda, use the existing local installer.

```bash
bash scripts/setup-macos.sh
source scripts/env.sh
```

Accept the SDK licenses when prompted. Source the environment script in each
new terminal. For an existing toolchain, set `JAVA_HOME` and `ANDROID_HOME`
to the installed JDK and SDK. With the command-line tools installed as
`latest`, run the following.

```bash
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
```

Build and check the APK with either setup.

```bash
chmod +x gradlew
./gradlew --version
./gradlew --no-daemon assembleDebug test lint
python3 scripts/verify_apk.py app/build/outputs/apk/debug/app-debug.apk
cp app/build/outputs/apk/debug/app-debug.apk AirTouch-v0.4.0-debug.apk
```

Gradle uses 8.11.1, AGP 8.9.2 and Kotlin 2.1.20. The first build needs
internet for Gradle, dependencies and the pinned Google hand and face models.
`:app:preBuild` runs `prepareHandModel`, `prepareFaceModel` and `prepareLicense`. Each model task
rejects a bad SHA-256 and reuses a matching generated file. The license task copies
the upstream MIT license. `clean` removes the generated assets. Gradle's
`--offline` flag alone does not disable a custom download task. For a
disconnected rebuild, preserve both models and prime all Gradle caches first.

The verifier needs the generated model from the same checkout, `apkanalyzer`
on PATH, and SDK 35.0.0 `apksigner` and `zipalign`. It checks the signature,
alignment, application ID and version, permissions, disabled metrics backend,
both ARM libraries, ARM64 ELF alignment, license and uncompressed model bytes.

## Install on a test device

Use an ARM64 or ARMv7 device with Android 13+ and a front camera. Install
the downloaded APK from a trusted run using Android's package installer, or
enable USB debugging, authorize a single test device and run the following.

```bash
adb devices -l
adb -d install -r AirTouch-v0.4.0-debug.apk
adb -d shell am start -n dev.gestureos/.MainActivity
```

AirTouch shares `dev.gestureos` with upstream. Android requires the same
signing certificate for an update. Clean CI runners may generate different
debug keys. If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, use a
build signed by the original key or a separate test device. Uninstalling the
old app erases its settings. Debug builds are for testing only.

## Test procedure

See the [gaze acceptance checklist](PHASE_3.md) and the [hand and wink checks](PHASE_2.md).

- Run `./gradlew --no-daemon :app:testDebugUnitTest` for rapid feedback.
  Run `./gradlew --no-daemon :app:lintDebug` for debug lint. The full
  command above covers the project's test and lint tasks. Review
  `app/build/reports/tests/` and `app/build/reports/lint-results-*`.
  Use `--stacktrace --console=plain` to diagnose a failure.
- On Android 13 and Android 15, start in airplane mode with Wi-Fi off before
  first launch. Verify tracking is initially off. Deny camera access and
  confirm safe recovery. Grant it, allow notifications, then check preview,
  hand landmarks and recognition in both orientations. Test a 16 KiB ARM64
  device if available. `adb -d shell getconf PAGE_SIZE` should return 16384 there.
- Try all six local targets and the [gesture table](../README.md#gestures).
  Confirm one selection per held pinch, no delayed selection after hand loss,
  and rate-limited volume changes. Switch modes and confirm exclusivity.
- On a trusted build only, manually enable **AirTouch cursor control** in
  Android Accessibility settings. Return to AirTouch and separately enable
  system control. Test taps, swipes, Back and Home on harmless test screens.
  Lock, rotate and disconnect the service. Confirm the cursor disarms.
- Test leaving the app with background tracking off and on. Check **Stop
  tracking** in the notification and **Stop camera** in the app independently.
  Confirm the camera indicator clears and no further interaction occurs.
  Deny notifications and verify the in-app warning and stop path. Test camera
  privacy controls, permission revocation, camera contention and a cold restart.
- Record device, API level, ABI, page size, commit, outcomes, timing and
  thermal observations. Avoid sharing personal images, coordinates or raw logs.
