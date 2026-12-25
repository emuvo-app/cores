# emuvo-game_retro

From this repository: `./fetch-upstream.sh emuvo-game_retro` puts the upstream tree at the exact commit into
`upstream-src/` (or use the submodule `upstream/emuvo-game_retro`). Emuvo's files are in `emuvo/` at the
same paths as in Emuvo's repository, so `emuvo/` is the "open tree" the steps below start from
(`CORES_WORK=../upstream-src`). Emuvo's modifications are listed in `patches/PATCHES.tsv`.


Source tree of Emuvo: commit 4ddc7e7c952f3f4e5034843ee3a6af1ec974264d, app versionName 0.2.1 / versionCode 6, edition prod.
Emuvo's libretro screen (:retro / :probe), libmbgl.so (tools/glshim), libmbcoreprobe.so.

Status: **COMPLETE (Emuvo's own code, all in this archive)**.

Unpack the _build-base archive first (Gradle build, open host, build-cores.sh, place-cores.sh, cores.lock); this archive goes on top of it.

## How the binary is built

Part of the Gradle build: `./gradlew -PmbHost=open -PmbEdition=prod :open-host:assembleOpenDebug`.
libmbgl.so: `GLSHIM_OUT=<out> bash tools/glshim/build-glshim.sh` (fetches libretro-common's libretro.h, MIT, at a pinned commit); libmbcoreprobe.so: game_retro/src/main/cpp (ndk-build through Gradle).

Order in Emuvo's build machine (tools/mac/pipeline.sh, BUILD=1): build-cores.sh for every line of
cores.lock, then build-archive.sh / build-atrac.sh / build-glshim.sh / build-ps2front.sh, then
place-cores.sh, then libmbgl.so -> game_retro, libmbps2.so -> core_ps2_armsx2, libmbn64.so -> core_n64,
libmbarchive.so / libmbatrac.so -> app, then Gradle (-PmbEdition=prod).

## Toolchain (pinned in this repository)

| Tool | Version | Where it is set |
|---|---|---|
| Android NDK | 29.0.14206865 | build.gradle (NDK_VERSION), tools/mac/setup.sh, tools/devci/setup-dev-ci.sh |
| CMake | not pinned: the newest `cmake;x.y.z` of sdkmanager when the build machine was set up (the dev CI uses 4.1.2) | tools/mac/setup.sh (CMAKE_PKG), tools/devci/setup-dev-ci.sh |
| Ninja | not pinned (system / SDK CMake's ninja) | tools/cores/build-cores.sh (-G Ninja) |
| Android Gradle Plugin | 9.4.1 | build.gradle |
| Gradle | 9.6.0 | gradle/wrapper/gradle-wrapper.properties |
| Kotlin (compose / serialization plugins) | 2.4.21 | build.gradle |
| JDK | 21 (Temurin, latest 21 GA at setup) | tools/mac/setup.sh |
| compileSdk / minSdk / targetSdk | 37 / 23 / 36 | build.gradle |
| ABI | arm64-v8a (armeabi-v7a too with -PmbAbi32=true / CORES_ABI=armeabi-v7a, tools/abi32) | app/build.gradle, tools/cores/build-cores.sh |
| Python 3 | any 3.x (patch scripts) | tools/cores/*/*.py |

Build environment variables that change the native output: ANDROID_NDK_HOME (required), CORES_ABI,
DOLPHIN_NDK (Dolphin only; upstream 2609 pins NDK 30.0.15729638, Emuvo uses the NDK above unless set),
ARMSX2_PGO (on by default: upstream's platforms/android/pgo/armsx2.profdata), PLAY_LTO.

### Detected on the machine that made this archive

- NDK: not found (ANDROID_NDK_HOME not set)
- cmake: not found
- ninja: not found
- python3: Python 3.10.12
- host: Linux aarch64
