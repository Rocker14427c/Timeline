# DEPENDENCIES.md — what this project depends on, and why

## Runtime dependencies (app)

**None — and this is deliberate.** The app uses only the Android SDK
(`android.app.Activity`, `android.widget.RemoteViews`, framework canvas/graphics) and the
Java standard library on the JVM side. There is no `INTERNET` permission and no analytics,
crash reporting, advertising, or network SDK of any kind.

| Candidate | Considered? | Decision / reason |
|---|---|---|
| AndroidX core/activity/lifecycle | Yes | Rejected for now: pulls Gradle/AGP + Google Maven into the build; the hand-rolled approach covers the same ground at zero dependency cost. May be adopted in a future Compose migration (IDEAS). |
| Compose BOM (2026.11.01) + M3 | Yes | Rejected this session (see IMPROVEMENT_PLAN.md §3). Verified latest: Compose BOM 2026.11.01; Kotlin 2.4.21; AGP 9.4.0. |
| Glance (app widgets) | Yes | Rejected: `RemoteViews` + `Chronometer` already provide a zero-dependency live countdown; Glance would add a big dependency tree for no functional gain. |
| Room / DataStore | Yes | Rejected: mirrored SharedPreferences + JSON codec are sufficient, offline and tiny; the new migration framework + quarantine cover the reliability gap Room would address. |
| Material Components (`material-components-android`) | Yes | Rejected: design system is hand-rolled (IMPROVEMENT_PLAN.md §7) to keep the APK ~1 MB and the build SDK-only. |
| WorkManager / foreground service | Never | Countdown is `Chronometer`-driven; no per-second wakeups; a service is explicitly out of scope. |
| kotlinx.coroutines | Rejected | Single-threaded executor suffices; no coroutines runtime added. |

## Build-time tools (not runtime)

| Tool | Why |
|---|---|
| Android SDK (platform, build-tools) | APK compile/link/sign. GitHub CI runners ship it; local builds need `ANDROID_HOME`. |
| OpenJDK tools.jar (OpenJDK 8 javac) | **Local offline verification only** (sandbox without a JDK). Not part of the product, not committed (`.tools/` is gitignored). |
| JetBrains mockJDK-1.8 `rt.jar` | **Local offline compile-time API signatures only** (IntelliJ test fixture, public in `JetBrains/intellij-community`). Never executed, never committed. |
| `tools/stubs/java/text`, `tools/stubs/java/time` | Signature-only stubs of `java.text`/`java.time.ZoneId` for the offline compile path above; the real platform classes are used at runtime. |

## Permissions

`RECEIVE_BOOT_COMPLETED` (widget restore after boot), `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`
(optional one-time onboarding request, skippable), `POST_NOTIFICATIONS` (added in Phase 5 for
opt-in notifications; runtime-requested at the moment of need), custom signature permission
`com.timeline24.tracker.SEND_TICK` (guards the tick broadcast). **No other permissions;
`INTERNET` is forbidden** and enforced by `ci/apk-static-checks.sh`.

## Data retention & privacy

All data stays on the device (mirrored SharedPreferences + app-private quarantine directory).
Backup export is explicit user action via the system file picker; `allowBackup` is disabled.
