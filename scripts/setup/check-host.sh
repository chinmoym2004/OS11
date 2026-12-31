#!/usr/bin/env bash
# Reports whether this host can build the OS11Shield app and OS11.
# Read-only: installs nothing, starts no daemon, contacts no network, touches no device.
#
# Usage: check-host.sh [--require app|os]
#   Without --require it always exits 0 and only reports.
#   With --require it exits 1 when that track is blocked.
set -euo pipefail

# AOSP minimums from https://source.android.com/docs/setup/start/requirements (checked 2026-12-30).
readonly OS_MIN_RAM_GB=64
readonly OS_MIN_DISK_GB=400
# AGP 9.5 minimum JDK; compileSdk in apps/os11shield/build.gradle.kts.
readonly APP_MIN_JDK=17
readonly APP_PLATFORM="android-37"

usage() { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; }

require=""
case "${1:-}" in
  "") ;;
  --require)
    require="${2:-}"
    case "$require" in app|os) ;; *) usage >&2; exit 2 ;; esac ;;
  -h|--help) usage; exit 0 ;;
  *) usage >&2; exit 2 ;;
esac

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
app_blockers=()
os_blockers=()

row() { printf '  %-18s %s\n' "$1" "$2"; }
have() { command -v "$1" >/dev/null 2>&1; }
number() { case "${1:-}" in ''|*[!0-9]*) echo 0 ;; *) echo "$1" ;; esac; }
first_line() { "$@" 2>&1 | sed -n 1p || true; }

system="$(uname -s)"
arch="$(uname -m)"

if [ "$system" = Darwin ]; then
  ram_gb=$(( $(number "$(sysctl -n hw.memsize 2>/dev/null)") / 1073741824 ))
  cpus="$(sysctl -n hw.ncpu 2>/dev/null || echo unknown)"
  os_name="macOS $(sw_vers -productVersion 2>/dev/null || echo unknown)"
else
  # MemTotal excludes memory the kernel reserves, so round to the nearest GiB.
  ram_gb=$(( ($(number "$(awk '/^MemTotal:/ {print $2}' /proc/meminfo 2>/dev/null)") + 524288) / 1048576 ))
  cpus="$(nproc 2>/dev/null || echo unknown)"
  os_name="$(. /etc/os-release 2>/dev/null && echo "${PRETTY_NAME:-$system}" || echo "$system")"
fi

# AOSP lives outside this repository, so measure its own volume when AOSP_ROOT is set.
disk_path="${AOSP_ROOT:-$root}"
while [ ! -d "$disk_path" ]; do disk_path="$(dirname "$disk_path")"; done
disk_gb=$(( $(number "$(df -Pk "$disk_path" | awk 'NR==2 {print $4}')") / 1048576 ))

echo "Host"
row "System" "$os_name ($system $arch)"
row "CPUs" "$cpus"
row "RAM" "${ram_gb} GiB"
row "Free disk" "${disk_gb} GiB at $disk_path"

echo
echo "App toolchain"

# macOS ships a java stub that fails when no JDK is registered, so test that it runs.
java_bin="java"
[ -n "${JAVA_HOME:-}" ] && java_bin="$JAVA_HOME/bin/java"
jdk_major=0
if java_version="$("$java_bin" -version 2>&1)"; then
  jdk_major="$(number "$(printf '%s\n' "$java_version" | sed -n 's/.*version "\([0-9]*\).*/\1/p' | sed -n 1p)")"
  row "JDK" "$(printf '%s\n' "$java_version" | sed -n 1p)"
else
  row "JDK" "not usable (JAVA_HOME=${JAVA_HOME:-unset})"
fi
[ "$jdk_major" -ge "$APP_MIN_JDK" ] || app_blockers+=("JDK $APP_MIN_JDK or newer not found; set JAVA_HOME")

if have git; then row "Git" "$(first_line git --version)"; else row "Git" "missing"; app_blockers+=("Git missing"); fi

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
sdk_note=""
if [ -z "$sdk" ]; then
  for candidate in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [ -d "$candidate" ]; then
      sdk="$candidate"
      sdk_note=" (ANDROID_HOME unset)"
      break
    fi
  done
fi

list_dir() { ls -1 "$1" 2>/dev/null | paste -sd ' ' - || true; }
if [ -n "$sdk" ] && [ -d "$sdk" ]; then
  row "Android SDK" "$sdk$sdk_note"
  row "  platforms" "$(list_dir "$sdk/platforms")"
  row "  build-tools" "$(list_dir "$sdk/build-tools")"
  row "  NDK" "$(list_dir "$sdk/ndk")"
  ls -d "$sdk/platforms/$APP_PLATFORM"* >/dev/null 2>&1 ||
    app_blockers+=("SDK platform $APP_PLATFORM not installed")
  if [ -n "$sdk_note" ] && [ ! -f "$root/local.properties" ]; then
    app_blockers+=("Gradle cannot find the SDK; export ANDROID_HOME=$sdk")
  fi
else
  row "Android SDK" "missing"
  app_blockers+=("Android SDK not found; set ANDROID_HOME")
fi

wrapper="$root/gradle/wrapper/gradle-wrapper.properties"
if [ -x "$root/gradlew" ] && [ -f "$wrapper" ] && [ -f "$root/gradle/wrapper/gradle-wrapper.jar" ]; then
  gradle_version="$(sed -n 's/.*gradle-\([0-9.]*\)-bin.*/\1/p' "$wrapper")"
  if grep -q '^distributionSha256Sum=' "$wrapper"; then
    row "Gradle wrapper" "$gradle_version, checksum pinned"
  else
    row "Gradle wrapper" "$gradle_version, no checksum"
    app_blockers+=("Gradle wrapper has no pinned checksum")
  fi
else
  row "Gradle wrapper" "missing"
  app_blockers+=("Gradle wrapper missing")
fi

# "adb version" does not start the server. "adb devices" would, so it is left out.
adb_bin="$(command -v adb || true)"
[ -z "$adb_bin" ] && [ -x "$sdk/platform-tools/adb" ] && adb_bin="$sdk/platform-tools/adb"
if [ -n "$adb_bin" ]; then row "adb" "$(first_line "$adb_bin" version)"; else row "adb" "missing (needed only for device tests)"; fi

echo
echo "OS11 platform build"
if [ "$system" != Linux ]; then
  row "Linux" "no: AOSP does not support building on $system"
  os_blockers+=("needs 64-bit Linux, this is $system")
else
  row "Linux" "$(first_line ldd --version)"
fi
[ "$arch" = x86_64 ] || os_blockers+=("needs x86-64, this is $arch")
[ "$ram_gb" -ge "$OS_MIN_RAM_GB" ] || os_blockers+=("needs ${OS_MIN_RAM_GB} GB RAM, found $ram_gb")
[ "$disk_gb" -ge "$OS_MIN_DISK_GB" ] || os_blockers+=("needs ${OS_MIN_DISK_GB} GB free, found $disk_gb")

if [ -r /dev/kvm ] && [ -w /dev/kvm ]; then
  row "KVM" "usable"
elif [ -e /dev/kvm ]; then
  row "KVM" "present, but this user has no access"
  os_blockers+=("no access to /dev/kvm; Cuttlefish needs the kvm group")
else
  row "KVM" "missing"
  os_blockers+=("no /dev/kvm; Cuttlefish cannot run")
fi

if have repo; then row "Repo" "$(command -v repo)"; else row "Repo" "missing"; os_blockers+=("Repo not installed"); fi

if have dpkg-query && dpkg-query -W cuttlefish-base >/dev/null 2>&1; then
  row "Cuttlefish" "cuttlefish-base $(dpkg-query -W -f='${Version}' cuttlefish-base)"
else
  row "Cuttlefish" "host package not found"
  os_blockers+=("Cuttlefish host packages not installed")
fi

verdict() {
  local name="$1"
  shift
  if [ "$#" -eq 0 ]; then
    echo "$name: READY"
    return
  fi
  echo "$name: BLOCKED"
  printf '  - %s\n' "$@"
}

echo
# The ${a[@]+...} form keeps bash 3.2 (macOS) from treating an empty array as unset.
verdict "App track" ${app_blockers[@]+"${app_blockers[@]}"}
verdict "OS track" ${os_blockers[@]+"${os_blockers[@]}"}

case "$require" in
  app) [ "${#app_blockers[@]}" -eq 0 ] ;;
  os) [ "${#os_blockers[@]}" -eq 0 ] ;;
esac
