# Fingertip

Fingertip lets a desktop assistant use Android apps. The owner can block individual apps. Protected apps always stay blocked.

## Development

- Android uses Kotlin, Compose, Room and Gradle. Use JDK 21 and Android SDK 37.
- The desktop CLI and MCP adapter use Node.js 20.19 or later and npm.
- Run `./gradlew testDebugUnitTest assembleRelease` in `android/`.
- Run `npm ci --prefix desktop` and `node --test desktop/*.test.mjs` from the repository root.

## Pairing

The owner enters the pairing code in the native Mac dialog or a private terminal. Keep codes and tokens out of chat and logs.
