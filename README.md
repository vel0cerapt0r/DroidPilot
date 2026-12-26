# DroidPilot

<p align="center"><img src="assets/droidpilot-icon.svg" width="160" alt="DroidPilot app icon"></p>

Native Android AI assistant built with Kotlin and Jetpack Compose.

## Current milestone
- Russian app shell with Chat, Phone, Files, Models, Plugins, Instructions and Python Sandbox sections.
- Experimental Python code runner packaged with Chaquopy. Code is sent over Binder to a dedicated Android service declared with `android:isolatedProcess=true`; the UI applies source-size, output-size and execution-time limits.
- OpenAI-compatible and Anthropic Messages chat connections, including model function/tool calling routed through the embedded MCP runtime when supported by the selected model.
- Chat replies stream token by token (SSE) and can be stopped with the Stop button. Transient network errors and HTTP 408/429/5xx responses are retried up to two times with a short delay.
- Conversation history is stored locally in app-private storage; the drawer supports search, rename and delete, and every message has a copy button.
- Phone action confirmation opens an in-chat dialog (Allow / Deny) before each mutating phone action.
- Local GGUF models: the app searches Hugging Face, checks each file against device RAM, free storage and CPU architecture, shows only compatible files, downloads the chosen one into app storage and runs it on-device through llama.cpp. The model is selected in the chat provider menu.
- The Files section lists, opens and deletes files in the user-selected workspace folder, including nested folders.
- A visual preview window opens for every file created in chat: HTML programs, games and websites render as a live page, images and PDF pages as pictures, Markdown as formatted text, Office/OpenDocument/EPUB documents as extracted text, and Python programs as runnable code. The latest generated file opens automatically when the reply finishes.
- Chat tools for image generation (`image.generate`) and editing the attached image (`image.edit`) through the provider's OpenAI-compatible `/images/generations` and `/images/edits` endpoints.
- Built-in integration plugins have operational tools: Calendar (list and add events), Contacts (search and add), Documents (list, read and create), GitHub (get file, put file, list and create issues) and Gmail (list and send). Calendar and Contacts ask for Android runtime permissions; GitHub and Gmail use encrypted access tokens.
- Screen capture tool `phone.screenshot` using Android 11+ AccessibilityService screenshot support; the screenshot appears in chat as an image.
- Optional input and output token prices per provider estimate the answer cost in USD and the daily total.
- Generated files can be opened in the visual window, saved to the workspace folder with one button, saved through the document picker, or shared through Android's share sheet.
- File attachments: common image formats, PDF, DOCX/XLSX/PPTX, OpenDocument, EPUB, RTF, text and structured data files, and text-bearing ZIP archives. Scanned PDF pages are rendered for Vision and can be processed by local Russian/English OCR.
- Local Tesseract OCR for images and the first five pages of scanned PDFs. Language data is downloaded on first use and then used locally.
- Video attachments are sampled into up to five timestamped keyframes. AAC audio tracks are extracted from supported video containers and can be transcribed through the configured OpenAI-compatible transcription endpoint.
- Audio attachments can be transcribed through a separately configured OpenAI-compatible /audio/transcriptions model (for example, whisper-1).
- Built-in DuckDuckGo web search and page opening tools for current information, with automatic search for time-sensitive questions.
- Adaptive Android launcher icon with a custom compass/orbit design.
- Embedded MCP JSON-RPC implementation (`initialize`, `ping`, `tools/list`, `tools/call`) runs inside DroidPilot; no external MCP server, tunnel or separate client is required for built-in phone tools.
- Built-in phone MCP tools: status, read visible screen text, open Android Accessibility settings, tap, swipe, type text and Back action. Phone actions are individually permission-gated in a dedicated settings screen.
- Add, edit and remove OpenAI-compatible or Anthropic API providers; provider metadata is stored in private app preferences and API keys are encrypted with Android Keystore (AES/GCM).
- Connection check sends the key in an Authorization header to the provider's /models endpoint.
- Plugin registry for installed extension manifests, with enable/disable and removal.
- Built-in plugin catalog now includes Calendar, Contacts, Gmail, Documents, GitHub and Code Execution. These modules can be added independently and start disabled; capability metadata is stored with each plugin.
- Create user-owned instruction plugins. These are declarative instruction extensions, not executable code.
- Import and export declarative plugin packages as JSON through Android's document picker. Packages are validated, size-limited, and installed disabled by default; duplicate plugin IDs are rejected. HTTPS URL import is also supported with bounded downloads and redirects disabled.
- User instructions can be created, edited, enabled/disabled, prioritized, and composed into the chat system prompt. Global, project-scoped and plugin-scoped instructions are exposed in the UI; projects are created and selected on the Instructions screen and in the chat header.
- Plugin manifests validate IDs and require HTTPS for remote API endpoints. Requested capabilities are represented explicitly; runtime permission enforcement and executable plugin isolation are not implemented yet.
- Unit tests cover provider validation, chat payload parsing, plugin manifest validation and instruction composition.
- GitHub Actions runs unit tests and compiles a debug APK on pushes and pull requests. Main-branch releases are built as release APKs and signed with a persistent keystore supplied through GitHub Actions Secrets. The same keystore must be retained for every future update.

## Current limitations
- HTTPS URL import currently accepts declarative instruction packages only. Redirects are rejected, downloads are size-limited, and packages are not cryptographically signed yet.
- Calendar, Contacts, Documents, GitHub and Gmail plugins now work through built-in tools once the plugin is enabled. Calendar and Contacts need Android runtime permissions from the Plugins screen. GitHub and Gmail need an access token saved in the plugin card: Gmail uses an OAuth access token (`gmail.modify`) because an in-app Google sign-in flow is not implemented yet. Phone MCP tools are implemented, but actual control requires the user to enable DroidPilot in Android Accessibility settings and separately enable each capability in DroidPilot. Phone action confirmation defaults to required and asks for approval in an in-chat dialog before every mutating phone action. Screen capture uses AccessibilityService.takeScreenshot and requires Android 11 or newer. MCP tool calling requires a provider model which supports OpenAI-compatible function calling. The Python sandbox is an early implementation: isolated-process startup, Chaquopy compatibility, timeout recovery and filesystem behavior still require verification on physical Android devices. PDF preview shows the first page only. Selected local files can also be attached to chat through Android's document picker. A public third-party catalogue, package signatures and executable plugin runtime are not implemented yet. Arbitrary downloaded code is not executed. Plugin package import supports declarative JSON instruction packages only. Remote API and executable plugin packages are not importable until their runtime and permission model are implemented.
- Conversation history is stored locally in app-private storage and is not synced across devices.
- Local models run on CPU only, without tool calling or web search, and the bundled llama.cpp engine ships arm64-v8a binaries only. Multi-part GGUF models, files above 12 GB and vision projectors are skipped. Compatibility is an estimate based on total RAM, free storage and ABI; the final speed and memory use depend on the device.
- Audio transcription requires a provider that implements OpenAI-compatible /audio/transcriptions and a separately configured transcription model. Anthropic Messages chat does not provide this transcription route.
- Video understanding is currently based on up to five still frames, not continuous video playback. Video audio extraction currently supports AAC tracks; other codecs are reported and skipped. Audio files are limited to 12 MiB per transcription request.
- OCR language files are downloaded from the official Tesseract data repository on first use; if the download is unavailable, the original image is still attached for a Vision-capable model.
- The current milestone has passed automated unit tests and APK compilation. Physical-device checks for media decoding, OCR, transcription providers, Accessibility and isolated Python execution are still pending.

## Persistent APK signing setup

Before the first signed release, create one Android release keystore and keep a secure offline backup. Never commit the keystore to the repository. Add these repository Actions secrets under **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64` — Base64 text of the `.jks` keystore file.
- `ANDROID_KEYSTORE_PASSWORD` — keystore password.
- `ANDROID_KEY_ALIAS` — key alias.
- `ANDROID_KEY_PASSWORD` — key password.

Example on Windows PowerShell after creating the keystore with `keytool`:

```powershell
keytool -genkeypair -v -keystore droidpilot-release.jks -alias droidpilot -keyalg RSA -keysize 4096 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\droidpilot-release.jks"))
```

Use the Base64 output as `ANDROID_KEYSTORE_BASE64`, alias `droidpilot` as `ANDROID_KEY_ALIAS`, and the passwords entered in `keytool` as the two password secrets. The same keystore and passwords must be used for every future release. Losing or changing this key prevents Android from installing future APKs as updates over an APK signed with the old key.

## Releases and APK downloads
Open the [Releases page](https://github.com/vel0cerapt0r/DroidPilot/releases) to download the latest APK. Every successful signed release pushed to `main` is published as a versioned GitHub Release (`v0.1.BUILD_NUMBER`). Each release includes the installable APK, automatically generated change notes, and GitHub's source archives for the exact tagged revision. Failed tests or failed APK builds never publish a release. Pull request builds run unit tests and compile a debug APK, but do not build signed releases or publish APK artifacts.

The [Actions page](https://github.com/vel0cerapt0r/DroidPilot/actions) remains available for build logs and temporary artifacts. Releases are the recommended download location.

## Building locally

Use the included Gradle wrapper (JDK 17 and Android SDK 35 with NDK/Chaquopy prerequisites are required):

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

## Contributing
Issues and pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) before submitting changes. The project is released under the [MIT License](LICENSE).

## Security
Never commit API keys, passwords, signing credentials, or personal data. Provider secrets are stored on-device using Android Keystore-backed encryption. Plugins must not receive device capabilities without explicit user consent.

## Roadmap
1. Public third-party plugin catalogue and signed package format.
2. Plugin permission approval and isolated runtime for supported extension types.
3. Instruction editing, import/export and project-specific profiles.
4. Provider/model adapters, streaming and conversation persistence.
5. Task routing, tool calls and confirmation policy.
6. Screen capture and AccessibilityService controls.
7. Storage Access Framework file operations.
8. Fully on-device model runtime and model downloads.
9. Usage accounting, budget controls and signed releases.
