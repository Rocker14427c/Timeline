#!/usr/bin/env bash
# Boots an Android emulator on a CI runner and waits until Android itself has finished booting.
#
# One implementation for both lanes, because the two runner families differ only in how they
# virtualise: Linux through /dev/kvm, Apple silicon through Hypervisor.framework. Emulator 37.x
# refuses software CPU emulation outright ("Software CPU emulation (-accel off) is not supported"),
# so a runner without an accelerator is reported as a distinct exit status rather than left to
# time out.
#
# Environment:
#   ANDROID_HOME   SDK root (required)
#   API            system image platform level            (default 34, the app's targetSdk)
#   AVD_NAME       AVD to create and boot                 (default tracker-test)
#   BOOT_TIMEOUT   seconds to wait for sys.boot_completed (default 600)
#   EMULATOR_LOG   where the emulator's own output goes   (default emulator.log)
#
# Exit status: 0 = booted, 2 = this runner cannot virtualise, 1 = anything else.
set -uo pipefail

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "emulator-boot: ANDROID_HOME is not set or missing ($SDK)" >&2
  exit 1
fi
API="${API:-34}"
AVD_NAME="${AVD_NAME:-tracker-test}"
BOOT_TIMEOUT="${BOOT_TIMEOUT:-600}"
EMULATOR_LOG="${EMULATOR_LOG:-emulator.log}"
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"
SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
AVDMANAGER="$SDK/cmdline-tools/latest/bin/avdmanager"
export ANDROID_SDK_ROOT="$SDK"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"

# Diagnostics go to stderr so that the one thing callers capture on stdout is the answer.
log() { printf '%s\n' "$*" >&2; }

case "$(uname -m)" in
  x86_64 | amd64) ABI="x86_64" ;;
  arm64 | aarch64) ABI="arm64-v8a" ;;
  *) ABI="$(uname -m)" ;;
esac
IMAGE="system-images;android-$API;google_apis;$ABI"
log "runner: $(uname -sm) -> abi $ABI, image $IMAGE"

# ---------------------------------------------------------------- acceleration
# Reported separately from a boot failure: this is a property of the runner, not of the app, and
# callers skip the emulator phase instead of failing the build when it is missing.
probe_accelerator() {
  case "$(uname -s)" in
    Linux)
      if [ ! -e /dev/kvm ]; then
        log "accelerator: none - /dev/kvm does not exist on this runner"
        return 1
      fi
      ls -l /dev/kvm >&2
      if [ -r /dev/kvm ] && [ -w /dev/kvm ]; then
        log "accelerator: kvm"
        return 0
      fi
      # The device exists on GitHub-hosted Linux runners but is owned by root:kvm, so the runner
      # user cannot open it. That is a permissions problem with a documented fix (a udev rule),
      # not a missing capability, and it is worth saying which one this is.
      log "accelerator: none - /dev/kvm exists but $(id -un) cannot open it"
      log "               groups: $(id -Gn)"
      log "               fix: install the kvm udev rule (mode 0666) before booting"
      return 1
      ;;
    Darwin)
      sysctl kern.hv_support kern.hv_vmm_present 2>&1 | sed 's/^/accelerator: /' >&2
      "$EMULATOR" -accel-check 2>&1 | sed 's/^/accelerator: /' >&2
      if "$EMULATOR" -accel-check > /dev/null 2>&1; then
        log "accelerator: hypervisor.framework"
        return 0
      fi
      log "accelerator: none - emulator -accel-check failed"
      return 1
      ;;
    *)
      log "accelerator: unknown platform $(uname -s)"
      return 1
      ;;
  esac
}
probe_accelerator || exit 2

# ---------------------------------------------------------------- system image
if [ ! -d "$SDK/system-images/android-$API/google_apis/$ABI" ]; then
  log "installing $IMAGE"
  [ -x "$SDKMANAGER" ] || { log "sdkmanager not found at $SDKMANAGER"; exit 1; }
  yes | "$SDKMANAGER" --licenses > /dev/null 2>&1 || true
  "$SDKMANAGER" "platform-tools" "emulator" "$IMAGE" 2>&1 | tail -5 >&2 || exit 1
fi
[ -x "$ADB" ] || { log "adb not found at $ADB"; exit 1; }
[ -x "$EMULATOR" ] || { log "emulator not found at $EMULATOR"; exit 1; }

# ---------------------------------------------------------------- AVD
# avdmanager parses its repository XML through JAXB, which the JDK removed in 11, so on a JDK 17
# runner it dies with NoClassDefFoundError: javax/xml/bind/annotation/XmlSchema. Try it first - it
# works where the image ships a newer cmdline-tools - then write the same AVD by hand, which is all
# the emulator actually reads: <name>.ini next to <name>.avd/config.ini.
create_avd() {
  if [ -x "$AVDMANAGER" ]; then
    echo no | "$AVDMANAGER" create avd -n "$AVD_NAME" -k "$IMAGE" -d pixel_5 --force 2>&1 | tail -8 >&2
  fi
  if [ -s "$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini" ]; then
    log "AVD created by avdmanager"
    return 0
  fi
  log "avdmanager produced no usable AVD; writing it directly"
  # The .avd directory must exist before config.ini can be written into it: an earlier attempt
  # skipped this and the emulator then fell back to a 32-bit 'arm' CPU and aborted with
  # "CPU Architecture 'arm' is not supported by the QEMU2 emulator".
  mkdir -p "$ANDROID_AVD_HOME/$AVD_NAME.avd" || return 1
  local sysdir="system-images/android-$API/google_apis/$ABI/"
  cat > "$ANDROID_AVD_HOME/$AVD_NAME.ini" <<EOF
avd.ini.encoding=UTF-8
path=$ANDROID_AVD_HOME/$AVD_NAME.avd
path.rel=avd/$AVD_NAME.avd
target=android-$API
EOF
  cat > "$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini" <<EOF
AvdId=$AVD_NAME
PlayStore.enabled=false
abi.type=$ABI
avd.ini.displayname=$AVD_NAME
avd.ini.encoding=UTF-8
disk.dataPartition.size=6G
hw.accelerometer=yes
hw.audioInput=no
hw.battery=yes
hw.camera.back=none
hw.camera.front=none
hw.cpu.arch=$ABI
hw.cpu.ncore=4
hw.dPad=no
hw.device.manufacturer=Google
hw.device.name=pixel_5
hw.gps=yes
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.initialOrientation=Portrait
hw.keyboard=yes
hw.lcd.density=440
hw.lcd.height=2340
hw.lcd.width=1080
hw.mainKeys=no
hw.ramSize=2048
hw.sdCard=no
hw.sensors.orientation=yes
hw.sensors.proximity=yes
hw.trackBall=no
image.sysdir.1=$sysdir
runtime.network.latency=none
runtime.network.speed=full
showDeviceFrame=no
skin.dynamic=yes
tag.display=Google APIs
tag.id=google_apis
vm.heapSize=228
EOF
  if [ ! -s "$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini" ]; then
    log "could not write $ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini"
    return 1
  fi
  log "AVD written directly for android-$API/google_apis/$ABI"
}
create_avd || exit 1
log "AVDs visible to the emulator: $("$EMULATOR" -list-avds 2>&1 | tr '\n' ' ')"
log "config.ini: hw.cpu.arch=$(sed -n 's/^hw.cpu.arch=//p' "$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini") image.sysdir.1=$(sed -n 's#^image.sysdir.1=##p' "$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini")"

# ---------------------------------------------------------------- boot
EMU_PID=""

# Cosmetic options only - nothing here changes what is booted, only how quietly. The emulator
# churns its option set between versions: 37.x removed -no-updates and aborts the whole launch with
# "unknown option", which is how the first run of this script failed on both lanes. So an option the
# binary rejects is dropped and the boot retried, rather than failing a lane over a flag.
EMU_OPTS=(-no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -no-updates)

start_emulator() {  # $1 = gpu mode
  nohup "$EMULATOR" -avd "$AVD_NAME" -gpu "$1" -accel on "${EMU_OPTS[@]}" \
    > "$EMULATOR_LOG" 2>&1 &
  EMU_PID=$!
  log "emulator pid $EMU_PID (gpu $1, opts: ${EMU_OPTS[*]})"
}

drop_option() {  # $1 = option to forget
  local kept=() opt
  for opt in "${EMU_OPTS[@]}"; do
    [ "$opt" = "$1" ] || kept+=("$opt")
  done
  EMU_OPTS=("${kept[@]}")
}

wait_for_boot() {  # $1 = seconds
  local deadline=$(( $(date +%s) + $1 ))
  "$ADB" start-server >&2 2>/dev/null || true
  while [ "$(date +%s)" -lt "$deadline" ]; do
    local boot
    boot=$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    if [ "$boot" = "1" ]; then return 0; fi
    if [ -n "$EMU_PID" ] && ! kill -0 "$EMU_PID" 2>/dev/null; then
      log "the emulator process exited while booting"
      tail -40 "$EMULATOR_LOG" >&2
      return 1
    fi
    sleep 5
  done
  log "boot timed out after $1s"
  tail -60 "$EMULATOR_LOG" >&2
  return 1
}

stop_emulator() {
  if [ -n "$EMU_PID" ] && kill -0 "$EMU_PID" 2>/dev/null; then
    kill "$EMU_PID" 2>/dev/null
    sleep 5
    kill -9 "$EMU_PID" 2>/dev/null
  fi
  "$ADB" -s emulator-5554 emu kill > /dev/null 2>&1 || true
}

# Retry on a rejected option (fast: the binary exits at once) and then on the gpu mode (slow).
attempt_boot() {  # $1 = gpu mode
  local tries=0 unknown
  while [ "$tries" -lt 6 ]; do
    start_emulator "$1"
    if wait_for_boot "$BOOT_TIMEOUT"; then return 0; fi
    unknown=$(sed -n 's/^unknown option: \(.*\)$/\1/p' "$EMULATOR_LOG" | head -1 | tr -d '\r')
    if [ -n "$unknown" ]; then
      log "the emulator rejected $unknown; dropping it and retrying"
      drop_option "$unknown"
      tries=$((tries + 1))
      stop_emulator
      continue
    fi
    return 1
  done
  log "gave up after $tries rejected options"
  return 1
}

if ! attempt_boot swiftshader_indirect; then
  log "retrying with -gpu host"
  stop_emulator
  attempt_boot host || { log "FAILED: the emulator did not boot"; "$ADB" devices >&2; exit 1; }
fi

"$ADB" wait-for-device
log "booted: API $("$ADB" shell getprop ro.build.version.sdk | tr -d '\r'), $("$ADB" shell wm size | tr -d '\r' | tail -1), $("$ADB" shell wm density | tr -d '\r' | tail -1)"
# Animations make taps and screenshots racy; the app's own motion respects these scales too.
"$ADB" shell settings put global window_animation_scale 0 >&2
"$ADB" shell settings put global transition_animation_scale 0 >&2
"$ADB" shell settings put global animator_duration_scale 0 >&2
# The smoke test reads /data/data/<pkg>/shared_prefs, which needs root; google_apis images allow it.
"$ADB" root >&2 2>/dev/null || true
sleep 3
"$ADB" wait-for-device
log "emulator ready"
exit 0
