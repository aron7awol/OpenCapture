# OpenCapture For Android

Android 9+; a rear camera with RAW and manual-control support is required.
Install the APK from [Releases](https://github.com/aron7awol/OpenCapture/releases),
allow camera access, and leave the app open on your trusted private LAN.
Select the phone and lens from a compatible desktop controller.

Android 0.4.34 includes experimental manual RAW support for two Huawei
cameras that omit the Android manual sensor flag. The Honor 9 STF-L09
(Android 9, rear 0) has adjustable focus. The P30 Lite MAR-LX1A (Android 10,
rear 3) has fixed focus. Recognition is automatic. Use the default schedule
or sequential capture, original DNGs and exposures up to one second. The
first capture after changing controls takes longer while the camera
discards a transition and checks two fresh RAW results. Full app testing
on these phones is pending.

The preview fits without scrolling. Stop/Resume and About are below it in
portrait and beside it in landscape. About includes version and updates.
Border and center guides are for aiming only and never enter the captures.
The screen stays awake while the app is visible and its server or an update
operation is active. Stopping the server allows sleep unless an update is still
running; backgrounding always releases it. The power button still works normally.
Update failures show a persistent error with Retry. Internet access to GitHub
is separate from the trusted-LAN camera connection.

Captures contain 1..32 original Bayer DNG files and actual Camera2 metadata.
Version 0.4.3/build 10 requests supported lens shading maps and preserves
them in the sidecar and DNG. Optional corrected averages advertise
`bayer-mean-v3`; install a compatible controller. See
[lens shading](../docs/lens-shading.md) for processing and device checks.
Version 0.4.4/build 12 reuses compatible RAW+preview sessions and verified
unchanged manual controls, overlaps up to two unfinished originals, and checks
fresh RAW exposure timing. Optional averaging overlaps saved-frame inspection
with the next exposure. Use the matching updated desktop importer for the new
timing rejection reason; physical speed and quality still require phone tests.
Version 0.4.5/build 13 skips repeated manual-preview settling for explicitly
identical requests verified by a completed still in the same healthy session.
It preserves scene settling, actual still metadata and per-frame shading maps;
mismatches invalidate reuse. Info/state now include optional battery percentage
and charging state. Physical verification of the new fast path remains pending.
Version 0.4.6/build 14 retains verified manual color during exposure-only changes,
preserves active sessions through foreground Wi-Fi rebinding, and adds bounded
camera recovery with stale-callback protection. Software/emulator tests passed;
physical camera-error recovery and shading stability remain unverified.
Files are temporary on the phone: the computer verifies receipt, then the phone
clears them. Failed downloads retry during the active session. Stop,
backgrounding, disconnect or expiry cancels work and clears remaining staging.
Old pre-update archives are left intact. The computer retains received originals.

## Build

Install JDK 17 and Android SDK platform 36/build-tools 36.0.0:

```sh
./gradlew --no-daemon assembleDebug lint testDebugUnitTest testReleaseUnitTest
```

Use `gradlew.bat` on Windows. Set `ANDROID_HOME` or `local.properties` with
`sdk.dir=...`. The APK is `app/build/outputs/apk/debug/app-debug.apk`.
Use the existing signing key for in-place updates. CI's temporary debug keys
are test-only; those APKs must not enter the public update feed.

## Update Feed

The app reads one feed file, named for its application ID:
`android-updates/io.github.aron7awol.opencapture.json` on this repository's
releases. `scripts/package_release.py` writes it. Copies published under a
previous application ID read `android-updates/android.json` instead and
accept only their own ID there.

## Moving Testers To A New Application ID

Android treats another application ID as another app, so an installed copy
cannot update into it. One last update of the previous app hands over:

1. Publish the app under the new ID as usual. Its `buildNumber` in
   `app/build.gradle.kts` must be at least two above the last build
   published under the previous ID.
2. Build the hand-over with the same signing key:
   `./gradlew -PopencaptureHandOverFrom=<previous application ID> assembleRelease`.
   It is this source under the previous ID, one build number lower.
3. Package it with `--hand-over-from <previous application ID>` and
   `--replaces-build <last build published under that ID>`. This writes
   `android.json`. Publish its versioned APK, then replace `android.json`.

The hand-over build tells its user that the app has moved, downloads the
new app from the new feed, checks its hash and that it carries the same
signing certificate, opens Android's installer, and then offers to
uninstall itself. Settings and permissions are not carried over. Publish
nothing else to `android.json` afterwards.

## Details

The phone advertises `_oc-camera._tcp` on TCP 8767. It is an unauthenticated
private-LAN server, not suitable for public Wi-Fi or port forwarding.
Normal RAW sizes prefer the largest advertised size <=13 MP; separate
maximum-resolution sensor modes are not enabled. Support, actual dimensions
and controls are recorded per device. Original-file capture does not demosaic or
average. Controllers can opt into [on-device Bayer averaging](../docs/frame-averaging.md)
on supported cameras.
Version 0.4.2 also supports optional [original-frame streaming](../docs/original-streaming.md)
so a compatible controller can receive/check frames during capture and request
replacements within the same locked burst. Streaming and phone averaging are
separate modes; original files remain unchanged.

[Usage](../README.md) | [Server API](../docs/camera-server.md) |
[Build/release guide](../docs/development.md) | [Testing](../docs/test-plan.md)

Android 0.4.1 source adds automatic [RAW diagnostics](../docs/raw-diagnostics.md)
to each frame's metadata. These compare native buffer samples and the saved DNG;
they do not classify darkness by themselves. Optional averaging checks each frame
and retains rejection evidence. Source can precede releases.

GPL-3.0-only: [LICENSE](../LICENSE), [third-party notices](THIRD_PARTY_NOTICES.md).
