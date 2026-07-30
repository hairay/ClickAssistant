# AGENTS.md

Android auto-clicker app (no root) built on AccessibilityService gestures. Single Gradle module (`:app`), Kotlin, no Compose — classic Views with viewBinding.

## Build & verify

- Windows: `.\gradlew.bat assembleDebug` (APK at `app/build/outputs/apk/debug/`).
- Requires JDK 17 and Android SDK (`sdk.dir` in `local.properties` or `ANDROID_HOME`). AGP 8.2.0, Gradle wrapper 8.5, compileSdk 34, minSdk 24, targetSdk 34, Kotlin 1.9.22.
- Unit tests: `.\gradlew.bat testDebugUnitTest` (JUnit 4, in `app/src/test/` — covers `MathExpressionEvaluator` and `ScriptAction`/`ScriptConfig` JSON round-trip; `org.json` is a `testImplementation` dependency because the framework already provides it at runtime). Fastest correctness check: `.\gradlew.bat compileDebugKotlin`. Runtime behavior needs a real device with Accessibility + overlay permissions enabled.
- Signed release: `.\gradlew.bat assembleRelease` uses `release.jks` (alias `clickkey`). The jks file is in `.gitignore` but exists in-tree — do not delete it. **Passwords are NOT in the build file** — they are read from `local.properties` (`CLICKASSISTANT_STORE_PASSWORD` / `CLICKASSISTANT_KEY_PASSWORD`) or same-named environment variables.
- Release builds run R8 (`isMinifyEnabled` + `isShrinkResources`); keep rules live in `app/proguard-rules.pro`.

## Architecture (non-obvious wiring)

- `ClickAccessibilityService` (gesture engine) and `FloatingControlService` (foreground overlay toolbar) communicate via the static singleton `ClickAccessibilityServiceManager.instance`, set in `onServiceConnected()` — not via binding or intents. Check it for null before use; the service may not be enabled.
- **`ClickAccessibilityServiceManager` is defined at the bottom of `FloatingControlService.kt:972`**, not in its own file. Do not look for it elsewhere.
- Gestures execute through `dispatchGesture()`; playback runs on a coroutine `Job` in the service with `isPlaying`/`isPaused` volatile flags and `onProgress`/`onFinished` callbacks. The floating panel has play/pause/stop buttons wired to `pausePlayback()`/`resumePlayback()`/`stopPlayback()`. During playback each gesture is awaited (`awaitClickGesture`/`awaitSwipeGesture` wrap the dispatch in `suspendCancellableCoroutine`), so the next action never overlaps an in-flight gesture.
- Scripts persist as JSON strings in SharedPreferences via `ScriptRepository` using `org.json` (not kotlinx.serialization / Gson). Keys are prefixed `"script_"`. `ScriptConfig.fromJson()` uses `optXxx` everywhere so partial/legacy JSON imports don't crash. Writes use `apply()` (async) so large scripts with Base64 templates don't block the main thread.
- New services or permissions must also be declared in `AndroidManifest.xml`; the accessibility service config lives in `res/xml/accessibility_service_config.xml` (only listens to `typeWindowStateChanged|typeWindowsChanged` — enough for foreground-app tracking; don't widen to `typeAllMask` without a reason).
- `FloatingControlService.currentActions` and the `config*` statics are shared mutable state — only touch them from the main thread (all existing callers already do).
- Playback safety guards: a single loop auto-stops after 2000 executed steps (`MAX_STEPS_PER_LOOP`) — it counts every step visit, not just consecutive jumps, so mixed click+GOTO loops can't bypass it; a triggered GOTO or STOP exits the action's `repeatCount` loop immediately.
- Coordinate scaling is unified: both gesture execution and color-condition sampling scale coordinates only when recorded vs. current screen size differ by >15% (`util/CoordinateScaler.computeScale()`) — don't reintroduce per-path scaling rules. The same scaler is used for the location-preview marker.

### Debugging aids

- `model/PlaybackLog.kt` — in-memory ring buffer (200 entries, not persisted) recording every playback step: gesture coordinates, condition hit/miss + branch, jumps, errors. Cleared on each `playActions()`. Viewed via MainActivity's 「📋 查看播放執行記錄」dialog.
- Condition instant test: the edit dialog's 「🧪 立即測試此條件」button calls `ClickAccessibilityService.testConditionOnce()` and shows hit/miss plus details (actual vs target color hex, or found-node position) inline.
- Location preview: each action row's 📍 button shows a 1.5s overlay marker at the scaled landing point (`MainActivity.previewActionLocation()`); SWIPE shows both endpoints.

### Dynamic coordinate expressions

Coordinate fields (x1, y1, x2, y2) support math expressions evaluated at runtime by `MathExpressionEvaluator` (singleton in `util/`). Variables: `run`/`n`/`i`/`loop` (current iteration), `w`/`width`, `h`/`height`. Supports `+ - * / % ^`, `()`, and functions (`min`, `max`, `abs`, `floor`, `ceil`, `round`, `sin`, `cos`). Expressions are resolved in `ScriptAction.resolveCoordinates()` — don't parse coordinates as raw floats directly. `MathExpressionEvaluator.isValid()` exists for edit-time validation (the edit dialog rejects unparseable expressions instead of letting them silently evaluate to 0 at runtime).

### Condition matching (CONDITION action type)

The app has tri-mode condition checking: `TEXT_CONTAINS`/`VIEW_ID_MATCH` for standard Android UIs (uses `AccessibilityNodeInfo` tree), `COLOR_MATCH`/`COLOR_NOT_MATCH` for game engines (samples screen pixel color at target coordinates with tolerance), and `IMAGE_MATCH`/`IMAGE_NOT_MATCH` (template matching via ZNCC in `util/ImageMatcher.kt` — two-stage 1/4-scale coarse scan with summed-area tables + full-res refine; core is pure JVM and unit-tested). Condition results can trigger `CLICK_MATCHED_TARGET`, `GOTO_STEP`, `STOP_SCRIPT`, or `CONTINUE`. Relevant model: `ScriptAction.kt` (RunCondition, ConditionMatchMode, MatchResultAction enums). Node-tree search runs on a background dispatcher; `lockedTargetPackageName` (set by the screen inspector) is cleared when playback starts so cross-app scripts aren't constrained by a stale scan lock. All `AccessibilityNodeInfo` obtained during scans/searches are recycled via `recycleNode()` (deprecated no-op on API 33+, but still required on older devices to avoid exhausting the Binder node pool). `captureScreenBitmapSync()` is `suspendCancellableCoroutine` + 3s timeout, so screenshot callbacks that never arrive can't wedge playback.

Template images are captured from the screen via the edit dialog's 「✂️ 截取模板圖」button (`ClickAccessibilityService.captureTemplatePublic()` crops a 48/80/128px square at the tapped point), stored as Base64 PNG in `ScriptAction.templateImageBase64` (so script export/import carries them), and decoded through a bounded `LruCache` (max 15 entries, `getTemplateBitmap`; evicted entries are recycled) during playback. `ImageMatcher.findTemplate()` reuses pooled screen-size pixel/gray buffers to avoid ~20MB allocations per match. Match threshold: `imageMatchThreshold` (0-100, default 80).

## Files that matter

| File | Role |
|------|------|
| `app/…/model/ScriptAction.kt` | All data classes + enums + JSON serialization + `resolveCoordinates()` |
| `app/…/data/ScriptRepository.kt` | SharedPreferences persistence |
| `app/…/service/ClickAccessibilityService.kt` | Gesture engine (1272 lines) |
| `app/…/service/FloatingControlService.kt` | Overlay toolbar + `ClickAccessibilityServiceManager` singleton (974 lines) |
| `app/…/ui/MainActivity.kt` | Main settings UI (1222 lines) |
| `app/…/ui/ActionEditDialog.kt` | Shared add/edit action dialog (validates expressions via `MathExpressionEvaluator.isValid()`; 🧪 instant condition test) |
| `app/…/model/PlaybackLog.kt` | In-memory playback execution log (debugging) |
| `app/…/util/MathExpressionEvaluator.kt` | Coordinate expression parser |
| `app/…/util/CoordinateScaler.kt` | Unified >15%-threshold coordinate scaling policy |
| `app/…/util/ImageMatcher.kt` | ZNCC template matching (two-stage, SAT-accelerated) |
| `app/…/model/ScannedElement.kt` | Transient UI-element scan result (not persisted) |
| `app/src/main/AndroidManifest.xml` | Services, permissions, FileProvider |
| `res/xml/accessibility_service_config.xml` | Accessibility service flags |
| `res/xml/file_paths.xml` | FileProvider paths for script export |
| `app/src/main/assets/settings.json` | App default values (intervalMs, loopCount, etc.) + first-run default script — loaded by `MainActivity.applyAppDefaultsFromAssets()` at startup |

## Conventions

- Code comments, log messages, UI strings, and docs are Traditional Chinese — keep new user-facing text and comments consistent.
- User-visible strings go in `res/values/strings.xml`.
- Package root: `com.clickassistant` under `app/src/main/java/com/clickassistant/`.
