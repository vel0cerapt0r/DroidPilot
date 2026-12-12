# DroidPilot

Native Android AI assistant built with Kotlin and Jetpack Compose.

## Current milestone
- Russian app shell with Chat, Phone, Files and Models sections.
- GitHub Actions builds a debug APK on pushes to `main`.

## Get the APK
Open the repository's Actions tab, select the latest **Android APK** run, then download the `DroidPilot-debug` artifact.

## Security
Never commit API keys or signing credentials. Provider secrets will be stored on-device using Android Keystore-backed encryption.

## Roadmap
1. Provider/model registry and secure credential storage.
2. Chat transport, streaming and conversation persistence.
3. Task routing, tool calls and confirmation policy.
4. Screen capture and AccessibilityService controls.
5. Storage Access Framework file operations.
6. Fully on-device model runtime and model downloads.
7. Usage accounting, budget controls and signed releases.
