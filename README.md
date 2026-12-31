# SLORA V4
Kotlin/Compose Android prototype. Debug-signed APK only; do not publish to Play Store.

## New in V4
- Explicit foreground Hey SLORA listener using Android SpeechRecognizer. English wake phrase only; speech recognition can require network and vary by device. No background or always-on wake word.
- Gemini Live API uses gemini-live-1 with 10 prebuilt voice presets and preview. Voice gender is not guaranteed. Live quota depends on account/project and may be exhausted; errors are displayed. No free-tier guarantee. Voice preview uses API quota.
- Gemini Live function calling for Home, Back, Recents, Notifications and exact installed-app opening. Every action requires in-app confirmation, max 10 per session. No screen reading, arbitrary taps, typing, messaging, payments, or destructive operations. Android may background the app and stop the Live session when opening an app; no background control.
- API key remains stored in Android Keystore-backed storage. Direct client API key is not appropriate for production distribution; use a backend and ephemeral tokens before sharing.

## Build
GitHub Actions installs Gradle 8.10.2, JDK 17 and Android SDK, builds debug APK, and publishes a prerelease. No Gradle wrapper included. No local build or device testing was performed.

V5 source changes: live phone control can open a dialer or prefilled SMS draft only after explicit confirmation. The person must tap Call or Send; no direct calling or SMS permissions are requested. This source has not been compiled or device-tested in this environment.

V6: Adds quick settings navigation. All AI phone actions still require per-action approval. No arbitrary screen access or direct SMS/calls. APK build requires GitHub Actions.

V7: Adds per-action-approved exact-label taps and scrolling in non-sensitive apps. No arbitrary typing, automatic sending, purchases or credential handling. Not tested on a device.
