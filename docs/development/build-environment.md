# Build environment

Requirements checked 2026-12-30. Run the host check on every machine:

```bash
bash scripts/setup/check-host.sh
```

`--require app` or `--require os` makes it fail when that track is blocked. The script installs nothing, contacts nothing and does not start the ADB server.

## App

macOS or Linux, JDK 17, SDK platform 37 and build-tools 36.0.0. Gradle comes from the wrapper. On this Mac:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
```

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
```

Gradle will not download SDK parts by itself (`android.builder.sdkDownload=false`), so the build cannot change the host.

The normal build leaves out the packet forwarder in `native/forwarder`, which is switched off anyway. To include it, install Go 1.27.5 and NDK 28.2.13676358, put `go` on the `PATH`, and add `-Pos11.forwarder`:

```bash
./gradlew -Pos11.forwarder :apps:os11shield:assembleDebug
```

The first build downloads the Go libraries pinned in `go.sum`. To test and fuzz the forwarder without Android, see the [packet lab](../../prototypes/packet-stack/README.md). The lab itself is also left out of the normal build, and needs Rust as well.

## OS

| | Minimum | Preferred |
|---|---|---|
| System | x86-64 Linux, glibc 2.17 or newer | Current Ubuntu LTS |
| RAM | 64 GB | 128 GB |
| Free disk | 400 GB | 2 TB NVMe |
| Virtualisation | KVM, for Cuttlefish | Bare metal |

macOS builds have been unsupported since June 2021. Google quotes about 40 minutes on 72 cores and 6 hours on 6 cores for a full build. A cloud VM works only with nested virtualisation, and paying for one needs approval.

An ARM64 Linux machine can run Cuttlefish images but does not meet the documented build requirements.

Set these in an env file outside Git: `AOSP_ROOT`, `MANIFEST_URL`, `MANIFEST_REV`, `LUNCH_TARGET`, `JOBS`. The host check measures free disk at `AOSP_ROOT` when it is set.

Sources: [AOSP requirements](https://source.android.com/docs/setup/start/requirements), [Cuttlefish](https://source.android.com/docs/devices/cuttlefish/get-started).
