# mupen64plus_next_gles3

From this repository: `./fetch-upstream.sh mupen64plus_next_gles3` puts the upstream tree at the exact commit into
`upstream-src/mupen64plus_next_gles3` (or use the submodule `upstream/mupen64plus_next_gles3`). Emuvo's files are in `emuvo/` at the
same paths as in Emuvo's repository, so `emuvo/` is the "open tree" the steps below start from
(`CORES_WORK=../upstream-src`). Emuvo's modifications are listed in `patches/PATCHES.tsv`.


Source tree of Emuvo: commit 4ddc7e7c952f3f4e5034843ee3a6af1ec974264d, app versionName 0.2.1 / versionCode 6, edition prod.
N64; GLideN64 is GPL-2.0-only; Emuvo replaces TextureFilters_xbrz.h and inserts into Android.mk; frontend libmbn64.so (tools/ps2front, MIT).

Status: **MISSING upstream tree**.

Unpack the _build-base archive first (Gradle build, open host, build-cores.sh, place-cores.sh, cores.lock); this archive goes on top of it.

## How the binary is built

1. Toolchain as above; `export ANDROID_NDK_HOME=<NDK 29.0.14206865>`.
2. Put the upstream tree at the commit of UPSTREAM.txt (with its submodules) into `$CORES_WORK/mupen64plus_next_gles3`
   (`upstream/` of this archive when it is there; otherwise build-cores.sh fetches it itself).
3. From the root of the open tree (_build-base archive + this archive unpacked on top of it):
   `CORES_WORK=<dir> CORES_OUT=build/cores-out bash tools/cores/build-cores.sh mupen64plus_next_gles3`
   This applies Emuvo's modifications (emuvo-patches/, and the arm of build-cores.sh in
   emuvo-patches/build-cores-arm-mupen64plus_next_gles3.sh.txt) and builds the library with the flags written there.
4. `bash tools/cores/place-cores.sh build/cores-out` puts the library (and the engine's Java/res/assets) into its module.
5. Build the module with the open host instead of Emuvo's closed app:
   `./gradlew -PmbHost=open -PmbEdition=prod :open-host:assembleOpenDebug` (see open-host/README.md,
   tools/ci/open-build.sh). The game module is then installed with the open host.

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
