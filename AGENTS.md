# AirTouch engineering principles

Apply these rules across the repository.

- Keep all inference and controls usable offline from the first launch. Bundle verified models at build time. No required paid services, API keys, advertising or telemetry.
- Keep frames in memory only for immediate processing. Release camera images and native resources on every path. Avoid logging images, landmarks, screen content or identifying data. Review transitive dependencies and the merged manifest for data collection and new permissions.
- Start tracking only with explicit user intent and camera permission. Preserve the visible camera foreground service, notification Stop action and in-app stop. Explain Android's notification denial behavior. Accessibility is opt-in, with a separate control switch and no window content retrieval.
- Preserve working gestures, tuning, lifecycle protections and tests. Make focused changes. Avoid unnecessary rewrites and dependencies. Keep pure Kotlin policies independent of Android I/O.
- Maintain Android 15 compatibility, including 16 KiB page support. Keep Android 13 and both ARM targets unless a deliberate compatibility change is approved.
- Optimize for real-time mobile use. Keep one camera owner, bounded work and fresh observations. Profile inference, latency, missed frames, memory, battery and heat on hardware before tuning.
- Test every modification. Run relevant focused checks and `./gradlew --no-daemon assembleDebug test lint` for Android changes. Follow [the build guide](docs/BUILD_GUIDE.md) for package verification and device checks. State what ran, failures and environmental gaps. Never disable checks to make CI pass.
- Preserve the MIT license, upstream notices and third-party attribution. Keep signing keys, local tools, build outputs and personal test data out of Git. Update documentation when behavior or validation changes.
