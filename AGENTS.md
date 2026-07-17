# AGENTS.md

Android auto-clicker app (no root) built on AccessibilityService gestures. Single Gradle module (`:app`), Kotlin, no Compose — classic Views with viewBinding.

## Build & verify

- Windows: `.\gradlew.bat assembleDebug` (APK at `app/build/outputs/apk/debug/`).
- Requires JDK 17 and Android SDK (`sdk.dir` in `local.properties` or `ANDROID_HOME`). AGP 8.2.0, Gradle wrapper 8.5, compileSdk 34, minSdk 24.
- No tests, lint config, or CI exist. Fastest correctness check: `.\gradlew.bat compileDebugKotlin`. Runtime behavior needs a real device with Accessibility + overlay permissions enabled.

## Architecture (non-obvious wiring)

- `ClickAccessibilityService` (gesture engine) and `FloatingControlService` (foreground overlay toolbar) communicate via the static singleton `ClickAccessibilityServiceManager.instance`, set in `onServiceConnected()` — not via binding or intents. Check it for null before use; the service may not be enabled.
- Gestures execute through `dispatchGesture()`; playback runs on a coroutine `Job` in the service with `isPlaying`/`isPaused` volatile flags and `onProgress`/`onFinished` callbacks.
- Scripts persist as JSON strings in SharedPreferences via `ScriptRepository` using `org.json` (not kotlinx.serialization / Gson).
- New services or permissions must also be declared in `AndroidManifest.xml`; the accessibility service config lives in `res/xml/accessibility_service_config.xml`.

## Conventions

- Code comments, log messages, UI strings, and README are Traditional Chinese — keep new user-facing text and comments consistent.
- User-visible strings go in `res/values/strings.xml`.
