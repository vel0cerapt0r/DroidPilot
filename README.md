# DroidPilot

Native Android AI assistant built with Kotlin and Jetpack Compose.

## Current milestone
- Russian app shell with Chat, Phone, Files and Models sections.
- Add and remove OpenAI-compatible API providers in the Models section.
- Provider metadata is stored in private app preferences; API keys are encrypted with an AES/GCM key held by Android Keystore.
- Connection check sends the key in an Authorization header to the provider's /models endpoint.
- Provider endpoint validation and connection guard have unit tests.
- GitHub Actions runs unit tests and builds a debug APK on pushes and pull requests.

The current provider screen is an initial management layer. It does not yet send chat messages to the selected model, support non-OpenAI API formats, or implement automatic routing.

## Get the APK
Open the repository's Actions tab, select the latest successful **Android APK** run, then download the `DroidPilot-debug` artifact. Pull request builds run tests and compilation but do not publish APK artifacts.

## Contributing
Issues and pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) before submitting changes. The project is released under the [MIT License](LICENSE).

## Security
Never commit API keys, passwords, signing credentials, or personal data. Provider secrets are planned to be stored on-device using Android Keystore-backed encryption.

## Roadmap
1. Finish provider/model registry, editing, enable/disable and provider-specific API adapters.
2. Connect chat to a selected provider with streaming and conversation persistence.
3. Task routing, tool calls and confirmation policy.
4. Screen capture and AccessibilityService controls.
5. Storage Access Framework file operations.
6. Fully on-device model runtime and model downloads.
7. Usage accounting, budget controls and signed releases.
