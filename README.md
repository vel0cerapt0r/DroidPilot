# DroidPilot

Native Android AI assistant built with Kotlin and Jetpack Compose.

## Current milestone
- Russian app shell with Chat, Phone, Files and Models sections.
- Provider endpoint/model identifier validation with unit tests.
- GitHub Actions runs unit tests and builds a debug APK on pushes and pull requests.

## Get the APK
Open the repository's Actions tab, select the latest successful **Android APK** run, then download the `DroidPilot-debug` artifact. Pull request builds run tests and compilation but do not publish APK artifacts.

## Contributing
Issues and pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) before submitting changes. The project is released under the [MIT License](LICENSE).

## Security
Never commit API keys, passwords, signing credentials, or personal data. Provider secrets are planned to be stored on-device using Android Keystore-backed encryption.

## Roadmap
1. Provider/model registry and secure credential storage.
2. Chat transport, streaming and conversation persistence.
3. Task routing, tool calls and confirmation policy.
4. Screen capture and AccessibilityService controls.
5. Storage Access Framework file operations.
6. Fully on-device model runtime and model downloads.
7. Usage accounting, budget controls and signed releases.
