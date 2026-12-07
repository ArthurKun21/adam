# Plan: Fix deprecated API usages

## 1. Goal

Remove every compiler/IDE deprecation warning reported in the working tree without changing
observable behaviour:

| # | Location | Deprecation |
|---|---|---|
| 1 | `build-logic/convention/src/main/kotlin/ComposeDesktopConventionPlugin.kt:37` | `ComposePlugin.DesktopDependencies.currentOs` |
| 2 | `adam/src/main/kotlin/com/malinskiy/adam/request/logcat/LogcatSinceFormat.kt:28` | `byUnicodePattern` |
| 3 | `adam/src/main/kotlin/com/malinskiy/adam/request/logcat/LogcatSinceFormat.kt:32` | `byUnicodePattern` |
| 4 | `server/server-stub/src/main/kotlin/com/malinskiy/adam/server/stub/AndroidDebugBridgeServer.kt:79` | `async(context: Job)` |
| 5 | `server/server-stub/src/main/kotlin/com/malinskiy/adam/server/stub/AndroidDebugBridgeServer.kt:104` | `async(context: Job)` |
| 6 | `server/server-stub/src/main/kotlin/com/malinskiy/adam/server/stub/EmulatorConsoleServer.kt:59` | `async(context: Job)` |
| 7 | `adam/src/test/kotlin/com/malinskiy/adam/request/logcat/AsyncLogcatRequestTest.kt:85` | `SupressAll` |
| 8 | `adam/src/integrationTest/kotlin/com/malinskiy/adam/integration/LogcatE2ETest.kt:53` | `byUnicodePattern` |

No public API change: all edits are internal implementation details, test code, or build logic.
The command strings produced by `LogcatSinceFormat` stay byte-identical (covered by existing
`AsyncLogcatRequestTest` assertions).

## 2. Research findings

### 2.1 Compose desktop dependency

`ComposePlugin.DesktopDependencies` (compose-gradle-plugin 1.13.0) is deprecated as a whole:

- `currentOs` resolves at configuration time to `org.jetbrains.compose.desktop:desktop-jvm-<os>`.
- The deprecation message: Compose now publishes an artifact containing binaries for all
  supported desktop operating systems; non-target binaries are stripped during packaging.
- Verified against Maven Central module metadata: `desktop-jvm-macos-arm64:1.13.0` now *depends on*
  `org.jetbrains.compose.desktop:desktop:1.13.0`, which in turn (via `desktop-jvm`) brings
  `foundation`, `material`, `runtime`, `ui`, `ui-tooling-preview` and `ui-util`. So the all-OS
  `desktop` artifact is the direct replacement.
- `org.jetbrains.compose.composeVersion` (used by every `Dependencies` getter) is `internal`,
  so a build-logic convention plugin cannot read it. However `fun DependencyHandler.compose(
  groupWithArtifact: String)` is a public, non-deprecated top-level helper that appends the
  plugin's own version — this keeps coordinates explicit without duplicating the version from
  `gradle/libs.versions.toml`.

### 2.2 kotlinx-datetime format strings

`byUnicodePattern` is discouraged in kotlinx-datetime 0.8.0. `formatAsKotlinBuilderDsl` is a
build-time helper of the kotlinx-datetime repository, not part of the published JVM artifact
(checked the 0.8.0 jar), so the builder DSL is written by hand.

Field defaults in 0.8.0 (`DateTimeFormatBuilder`):

- `year(padding = Padding.ZERO)` → zero-padded to 4 digits
- `monthNumber()` / `day()` / `hour()` / `minute()` / `second()` → zero-padded to 2 digits
  (`dayOfMonth()` is itself deprecated in 0.8.0 in favour of `day()`)
- `secondFraction(fixedLength: Int)` → exact digit count (overload without defaults wins over
  `secondFraction(minLength, maxLength)` for a single argument)
- `char(Char)` literal

Mapping:

| Pattern | Builder |
|---|---|
| `MM-dd HH:mm:ss.SSS` | `monthNumber() '-' day() ' ' hour() ':' minute() ':' second() '.' secondFraction(3)` |
| `yyyy-MM-dd HH:mm:ss.SSS` | `year() '-' monthNumber() '-' day() ' ' hour() ':' minute() ':' second() '.' secondFraction(3)` |

### 2.3 `async(context = job)`

kotlinx-coroutines deprecates passing a `Job` to coroutine builders because it detaches the
coroutine from structured concurrency. Both `AndroidDebugBridgeServer` and
`EmulatorConsoleServer` implement `CoroutineScope` and own a `SupervisorJob` that is *only* used
to parent the accept loops and to be cancelled in `dispose()` / `close()`. The structured
equivalent is to put the job in the scope's context and call plain `async { }`:

```kotlin
private val job = SupervisorJob()
override val coroutineContext: CoroutineContext get() = executionDispatcher + job
```

The launched coroutine keeps the same parent (`SupervisorJob`), `isActive` inside the loop keeps
referring to the coroutine's own job, and `job.complete()` / `cancelChildren()` /
`cancelAndJoin()` keep working unchanged. `newFixedThreadPoolContext` is not deprecated in
coroutines 1.11.0, so it stays.

### 2.4 `SupressAll`

Typo-compat alias of the public `suppressAll` val in `ChanneledLogcatRequest.kt`; the only user is
the test, so it is simply renamed.

## 3. Changes

### 3.1 `build-logic/convention/src/main/kotlin/ComposeDesktopConventionPlugin.kt`

- Add `import org.jetbrains.compose.compose`.
- Drop `val composeDependencies = ...dependencies`.
- Replace `add("implementation", composeDependencies.desktop.currentOs)` with
  `add("implementation", compose("org.jetbrains.compose.desktop:desktop"))`.
- `ComposeExtension` import stays (used for the `desktop { }` extension block).

Fallback if the helper is ever removed: add
`compose-desktop = { module = "org.jetbrains.compose.desktop:desktop", version.ref = "compose" }`
to the version catalog, depend on it from `samples/desktopApp`, and drop the line from the
convention plugin.

### 3.2 `adam/.../request/logcat/LogcatSinceFormat.kt`

- Replace both `LocalDateTime.Format { byUnicodePattern(...) }` definitions with the explicit
  builder DSL from 2.2.
- Remove the now unused `kotlinx.datetime.format.byUnicodePattern` import.

### 3.3 `adam/src/integrationTest/.../integration/LogcatE2ETest.kt`

- Same builder-DSL replacement for the local `sinceFormatter` (only used by `Log.toString()`).
- Remove the `byUnicodePattern` import.

### 3.4 `server/server-stub/.../AndroidDebugBridgeServer.kt`

- `coroutineContext` getter returns `executionDispatcher + job`.
- `async(context = job) { ... }` → `async { ... }` in `multipleSessions` and `listen`.

### 3.5 `server/server-stub/.../EmulatorConsoleServer.kt`

- `coroutineContext` getter returns `executionDispatcher + job`.
- `async(context = job) { ... }` → `async { ... }` in `startAndListen`.

### 3.6 `adam/src/test/.../request/logcat/AsyncLogcatRequestTest.kt`

- `SupressAll` → `suppressAll` (same package, no import change).

## 4. Verification (executed)

1. `./gradlew spotlessApply` — no reformatting needed; all files were already ktlint-clean.
2. `./gradlew :adam:compileKotlin :adam:compileTestKotlin :server:server-stub:compileKotlin
   --rerun-tasks` and `./gradlew -p build-logic :convention:compileKotlin --rerun-tasks` — zero
   `w:`/`e:` lines, i.e. none of the eight deprecations remain, and the intermediate
   `dayOfMonth()` deprecation found on the first compile is gone (`day()` is used instead).
3. `./gradlew :adam:test --tests "com.malinskiy.adam.request.logcat.*"` — the generated
   `logcat -T '07-02 03:41:07.000'` / `'2022-07-02 03:41:07.000'` strings are unchanged.
4. `./gradlew :adam:test --tests "com.malinskiy.adam.request.emu.EmulatorCommandRequestTest"` and
   `./gradlew :server:server-stub-junit5:test` — passes; covers `EmulatorConsoleServer` and
   `AndroidDebugBridgeServer` accept loops and shutdown paths.
5. `./gradlew :adam:compileIntegrationTestKotlin --rerun-tasks` — integration sources compile
   without warnings (the `LogcatE2ETest` itself needs a device, so it is compile-checked only).
6. `./gradlew assemble test` — full unit-test gate green.
7. `./gradlew :samples:desktopApp:dependencies --configuration runtimeClasspath` — confirms
   `org.jetbrains.compose.desktop:desktop:1.13.0` → `desktop-jvm` → `skiko-awt-runtime-all`, i.e.
   the all-OS artifact replaced the per-OS one as intended.

`./gradlew build` is not used as the gate because the root `check` task depends on the
device-bound `integrationTest` task.

## 5. Out of scope

- `plans/replace-java-time-with-kotlin-time.md` quotes the old `byUnicodePattern` call as a
  historical record; left untouched.
- No dependency upgrades; no behaviour changes.
