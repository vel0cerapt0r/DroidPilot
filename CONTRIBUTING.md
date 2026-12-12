# Contributing to DroidPilot

Thanks for helping improve DroidPilot.

## Before you start

- Search existing issues and pull requests before opening a new one.
- For substantial changes, open an issue first so the direction can be discussed.
- Keep changes focused. Prefer small pull requests that are easy to review.
- Never commit API keys, passwords, personal data, signing keys, or generated secrets.

## Development

- Android app: Kotlin, Jetpack Compose, Gradle.
- Use JDK 17.
- Build the debug APK with `gradle :app:assembleDebug`.
- Run unit tests with `gradle :app:testDebugUnitTest`.

## Pull requests

1. Describe the problem and the intended solution.
2. Include tests for new behavior and bug fixes.
3. Run the relevant tests and build before submitting.
4. Explain any permissions, network access, or sensitive-data handling introduced.
5. Update documentation when behavior or setup changes.

## Security issues

Do not publish exploitable vulnerabilities or private user data in public issues. Report them privately to the repository owner.
