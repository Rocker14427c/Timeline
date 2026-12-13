# Dependencies

What this project depends on, what it deliberately does not, and why. Every line here is checkable
from the repository: the build is `build.sh`, the checks are in `tools/`, the lanes are in
`.github/workflows/build.yml`.

## Runtime dependencies

**None.** The app links against the Android framework and nothing else.

| | |
| --- | --- |
| Language | Java, compiled `-source 8 -target 8` |
| UI | Framework views only: `LinearLayout`, `FrameLayout`, `ScrollView`, `TextView`, `ImageView`, `Switch`, `Dialog`, `View`. No AndroidX, no Material Components, no Compose, no Kotlin |
| Graphics | `GradientDrawable`, `VectorDrawable` XML, `Canvas` for the charts. No image library |
| Persistence | `SharedPreferences` plus JSON written by hand (`RoutineCodec.java` for the day's state, `core/BackupCodec.java` for exports). No Room, no SQLite, no serialization library |
| Scheduling | `AlarmManager.setAndAllowWhileIdle` from `Tracker.java` and `ui/Notifier.java`. No WorkManager, no `JobScheduler` |
| Notifications | `NotificationManager` channels built in `ui/Notifier.java`. No push service |

The design system that Material would have provided is reproduced in `ui/Ds.java`, `ui/ThemeManager.java`,
`ui/Widgets.java` and `ui/Sheet.java`: spacing scale, corner radii, type scale, light/dark/AMOLED palettes,
edge-to-edge bars, ripple backgrounds, bottom sheets. That is more code than adding a dependency, and it is
the reason the APK is 280 KB and the build needs no network access at all.

## Permissions

Six, none of them dangerous beyond the two the user is asked about:

| Permission | Why |
| --- | --- |
| `POST_NOTIFICATIONS` | The running-phase notification. Requested once, in context, and never re-asked after a denial - the settings row routes to the system screen instead |
| `RECEIVE_BOOT_COMPLETED` | Restores the day's alarms after a reboot |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Only when the user asks for reliable tracking; the request is explained first and is optional |
| `VIBRATE` | Haptic feedback on the controls that change what is being tracked |
| `BIND_QUICK_SETTINGS_TILE` | Required by the system to host a tile |
| `BIND_REMOTEVIEWS` | Required by the system to host a widget |
| `com.timeline24.tracker.SEND_TICK` | Signature-level, self-defined: only this app can send itself a tick |

There is **no `INTERNET` permission**. The app cannot make a network request, so "your data never leaves the
device" is a property of the manifest rather than a promise. Backups go through the Storage Access Framework
to a location the user picks.

## Build dependencies

No Gradle. `build.sh` drives the SDK tools directly, in this order:

1. `aapt2 compile` / `aapt2 link` — resources and the manifest into `build/base.apk`
2. `javac` — 46 source files, `-Xmaxerrs 500`, into `build/classes`
3. `d8 --release --min-api 26` — bytecode to dex
4. `zipalign` + `apksigner` — the signed artifact at `dist/24h-activity-tracker.apk`

What that needs on the machine:

| Tool | Version | Notes |
| --- | --- | --- |
| JDK | 17 (Temurin in CI) | `javac` targets Java 8 bytecode; 17 is what the runners ship |
| `build-tools` | 37.0.0 observed in CI | Resolved as the highest installed, `sort -V` |
| `platforms/android-*` | android-36 observed in CI | Prefers the highest **stable** platform; a preview SDK once removed `Tile.TILE_STATE_*` and broke the tile, so beta/preview/rc platforms are skipped when a stable one exists |
| `cmdline-tools` | latest | Only used to install `build-tools;34.0.0` and `platforms;android-34` when nothing is present |

`ANDROID_HOME` or `ANDROID_SDK_ROOT` must point at an SDK. There is no dependency resolution step, no lock
file and no repository access during the build: nothing is downloaded.

The signing key lives at `keystore/tracker.keystore` and its password comes from the environment. **The
password is never printed** by any script, log or annotation.

## Test and check dependencies

| Tool | What it needs | What it proves |
| --- | --- | --- |
| `ci/apk-static-checks.sh --self-test` | none | Proves the APK checks match output `aapt2` actually produces, and that the checks asserting a permission is *absent* can fail. Needs no SDK, so it runs on every push |
| `run-tests.sh` | `javac` only | 46 test methods and 496 assertions across `tools/tests/EngineTest.java` and `tools/tests/RoutineEngineTest.java`, running the engine on a plain JVM with no Android |
| `tools/check-api.py` | Python 3, standard library | Every project symbol referenced across files actually exists (46 files, 71 types indexed). It attributes inner-class members to the enclosing type and does no type checking, so it is a spelling and existence check, not a compiler |
| `tools/check-ui-refs.py` | Python 3, standard library | Every `R.string`, `R.drawable`, `R.color`, `R.dimen`, `R.plurals` and `R.array` reference resolves, and the English and Hindi catalogues are aligned (330 strings each) |
| `tools/check-ui-layout.py` | Python 3, standard library | Seven static layout rules (six errors, one warning), see `docs/UI_AUDIT.md`. With `--against DIR` it also proves the rules still flag the shipped v1.3.51 tree |
| `tools/ui-gate.py` | Python 3, standard library | Four rules over `uiautomator` hierarchy dumps from a real device, `--self-test` covers them with fixtures |
| `tools/ui-find.py` | Python 3, standard library | Finds a node by label in a dump and prints its centre, so a script can tap it |

Python 3 with nothing but the standard library. `pyyaml` is used only to validate `build.yml` while editing
it and is not part of any check that runs in CI.

## CI dependencies

| Lane | Runner | Depends on | Status |
| --- | --- | --- | --- |
| `build` | `ubuntu-latest` | JDK 17, the SDK image, Python 3 | Blocking. Static checks, engine tests, signed APK |
| `release` | `ubuntu-latest` | The `build` job, `gh` | Publishes the APK to a GitHub Release on a `v*` tag or a `[release` commit message |
| `ui-verify` | `ubuntu-latest` | **`/dev/kvm`**, the emulator system image, `platform-tools` on `PATH` | Blocking. Boots an emulator, runs the launch gate, captures the UI, runs the layout gate |
| `emulator-macos` | `macos-latest` | Hypervisor.framework | **Advisory only.** `kern.hv_support` is `0` on these runners, so the emulator cannot virtualise; the lane still produces its diagnostics |

`/dev/kvm` exists on GitHub-hosted Linux runners but is owned by `root:kvm`, which the runner user is not in.
The lane writes `/etc/udev/rules.d/99-kvm4all.rules` with mode `0666`, reloads udev and triggers it. Removing
that step, or gating the lane on a `-e && -w /dev/kvm` test, stops the only lane that ever sees the app run.

The Android emulator itself is not reproducible across runs: it is installed from the runner image, and
version 37.3.10.0 exits on flags it does not recognise, so `ci/emulator-boot.sh` retries without the cosmetic
ones. Every `adb` call carries a `timeout`, because a hung `adb logcat` once consumed an entire job.

## What is deliberately absent

- **No dependency manager.** Adding Gradle would mean resolving AndroidX and Material from a repository at
  build time. The build works offline because it needs nothing that is not already in the SDK.
- **No third-party SDK.** No analytics, no crash reporting, no ads, no fonts, no icon packs. The 114
  drawables are generated vector XML in the repository.
- **No network access at runtime or at build time**, which is what makes the privacy claim verifiable.
- **No generated code.** `R` comes from `aapt2`; `BuildConfig` is written by `build.sh` from the manifest's
  `versionName` and `versionCode`, so the manifest is the single source of truth for the version.
