# Dependencies

Date: 2026-12-01 · Applies to the improve/ux-overhaul pass of 24H Activity Tracker.

## Policy

The app is offline, private and light: **no networking, analytics, crash-reporting or ad
libraries**, and no `INTERNET` permission (enforced by `ci/apk-static-checks.sh`).

Allowed dependency set for this pass (brief): AndroidX core, activity, lifecycle, navigation,
Compose BOM, Material 3, Glance (optional), DataStore or Room, Kotlin stdlib/coroutines.

## Runtime dependencies used: **none**

The new application layer stays on framework APIs only. Rationale per allowed item:

| Allowed dependency | Used? | Decision / justification |
|---|---|---|
| AndroidX core / activity / lifecycle | no | Edge-to-edge insets, predictive-back callback, `Activity` result contracts and lifecycle-aware ticking are all available as framework APIs at minSdk 26 (WindowInsets since 21, `setDecorFitsSystemWindows` since 30, `OnBackInvokedCallback` + `enableOnBackInvokedCallback` since 33 with graceful fallback). Avoiding the support stack keeps the APK small and the raw-toolchain build self-contained. |
| AndroidX navigation | no | The shell is four top-level destinations; a hand-rolled back-stack with `onBackPressedDispatcher`-equivalent framework handling is sufficient and keeps state restoration explicit. |
| Compose BOM / Material 3 | no | Rejected with the stack decision (docs/IMPROVEMENT_PLAN.md §b): dependency artifacts are unresolvable in the build environment (maven.google.com unreachable) and the Compose runtime conflicts with the size budget. Material 3 is implemented as a design system on framework Views (tonal palette, M3 type scale in sp, dynamic colour via public `android.R.color.system_*` resources with fixed fallback palette). |
| Glance | no | The live-countdown widget must keep the launcher-owned `Chronometer` (RemoteViews) per the brief; Glance adds runtime weight without benefit for this widget design. |
| DataStore / Room | no | State is one versioned JSON payload plus per-day segment files. Persistence reliability is achieved with atomic file semantics: write-to-temp + `File.renameTo`, dual mirrors, rolling backup and quarantine of undecodable payloads (Phase 1), all off the main thread. Room/DataStore would add schema/tooling overhead without changing the guarantee, and cannot be resolved in this build environment. |
| Kotlin stdlib / coroutines | no | The core engine must stay pure Java; the app layer stays Java for one-language consistency and because a Kotlin compiler/stdlib would be an extra runtime dependency for no user-visible benefit here. |

## Platform APIs replacing them (with version floors)

- `java.time` (API 26) and `java.util.Calendar` for DST-correct day arithmetic.
- `AlarmManager.setAndAllowWhileIdle` (API 23) for boundary wake-ups; no exact-alarm permission.
- `RemoteViews` + `Chronometer`/`setChronometerCountDown` (API 24) for the widget countdown.
- `NotificationManager` + `NotificationChannel` (API 26) for opt-in notifications (Phase 5);
  `POST_NOTIFICATIONS` is the only new permission and is requested at the moment of need.
- `TileService` (API 24) for the Quick Settings tile (Phase 5).
- `LauncherApps`/shortcut `Manifest` metadata (API 25) for launcher shortcuts (Phase 5).
- `LocaleManager` (API 33) + `localeConfig` resource with in-app locale override for older
  devices (Phase 2/3).
- Framework `android.R.color.system_accent*` (API 31) for dynamic colour.

## Kept permissions

- `RECEIVE_BOOT_COMPLETED` (unchanged) — re-settle after reboot.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (unchanged) — the optional one-time onboarding flow.
- `com.timeline24.tracker.SEND_TICK` (signature-level, unchanged) — guards the tick receiver.
- `POST_NOTIFICATIONS` (added in Phase 5, runtime-requested, gracefully deniable).

## Development-time toolchain (not shipped in the APK)

Local verification uses an SDK-toolchain assembled from the allowed hosts (JRE via PyPI
`jdk4py`, ECJ/tools.jar as javac, aapt2 via PyPI `aapt2`, d8/apksigner jars via npm packages,
API 34 `android.jar` via GitHub). CI continues to use the GitHub-hosted Android SDK
(build-tools 34.0.0) with the same `build.sh`. None of these are app dependencies; none are
vendored into the repository.
