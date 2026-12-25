# FFmpeg in Emuvo (libmbffmpeg.so) — LGPL-2.1 notice and how to replace it

<!-- SPDX-License-Identifier: MIT ; Copyright (C) 2026 Emuvo. Published with FFmpeg's source. -->

Emuvo plays the sound of PSP game previews (ICON1.PMF, SND0.AT3) in its library with the ATRAC3 and
ATRAC3plus decoders of **FFmpeg**, which is licensed under the **GNU Lesser General Public License,
version 2.1 or later** (LGPL-2.1-or-later). The full licence text is in Emuvo's *Licences* screen and in
`COPYING.LGPLv2.1` of the FFmpeg source.

## What is in the app

| File in the APK | What it is | Licence |
|---|---|---|
| `lib/arm64-v8a/libmbffmpeg.so` | FFmpeg **n7.1.1**, commit `db69d06eeeab4f46da15030a80d539efb4503ca8`, **unmodified**: libavcodec + libavutil with only the `atrac3` and `atrac3p` decoders, built as one shared library by `build-mbffmpeg.sh` (configure flags there; no `--enable-gpl`, `--enable-nonfree` or `--enable-version3`) | LGPL-2.1-or-later |
| `lib/arm64-v8a/libmbatrac.so` | Emuvo's JNI wrapper ("work that uses the Library"); it contains no FFmpeg code and links to `libmbffmpeg.so` dynamically (`DT_NEEDED libmbffmpeg.so`) | proprietary |

`libmbatrac.so` uses only FFmpeg's public API, under the symbol version `MBFFMPEG_7.1` (`mbffmpeg.map`):
`avcodec_find_decoder`, `avcodec_alloc_context3`, `avcodec_open2`, `avcodec_send_packet`,
`avcodec_receive_frame`, `avcodec_free_context`, `av_packet_alloc`, `av_new_packet`, `av_packet_unref`,
`av_packet_free`, `av_frame_alloc`, `av_frame_unref`, `av_frame_free`, `av_mallocz`,
`av_channel_layout_default`, and the public fields of `AVCodecContext`, `AVFrame`, `AVPacket` and
`AVChannelLayout` from FFmpeg's headers. A modified library works with the app as long as it stays
**interface-compatible** with FFmpeg 7.1 (libavcodec major 61, libavutil major 59) and exports these
functions under `MBFFMPEG_7.1` — which `build-mbffmpeg.sh` does for any FFmpeg 7.1.x tree.

## Source

This archive holds the complete source of the library as shipped: FFmpeg at the commit above
(`ffmpeg/`), and the files that build it: `build-mbffmpeg.sh`, `mbffmpeg.map`, this file.

## Building a modified library

Needs Linux or macOS, `git`, `make`, and the Android NDK (r27 or newer; Emuvo uses r28/r29).

```sh
export ANDROID_NDK_HOME=/path/to/android-ndk
# change FFmpeg in ./ffmpeg as you like, then:
MBFFMPEG_SRC=./ffmpeg MBFFMPEG_OUT=./out bash build-mbffmpeg.sh
# -> ./out/libmbffmpeg.so  (arm64-v8a, Android 6+, 16 KB page aligned)
```

## Putting it into the app

Android only runs a signed app, so the modified library goes into the app's APK, which you then sign
with your own key:

1. Get the APK files of your installed Emuvo: `adb shell pm path app.emuvo.emulator`, then `adb pull` each
   path (an install from Google Play has several: `base.apk`, `split_config.arm64_v8a.apk`, ...).
2. Replace `lib/arm64-v8a/libmbffmpeg.so` in the APK that contains it (usually
   `split_config.arm64_v8a.apk`) with your `out/libmbffmpeg.so`, stored **uncompressed**
   (`zip -0`), e.g. `cd x && zip -0 ../split_config.arm64_v8a.apk lib/arm64-v8a/libmbffmpeg.so`.
3. Align and sign **every** APK of the set with the same key of yours (Android SDK build-tools):
   `zipalign -f -P 16 4 in.apk out.apk` and `apksigner sign --ks my.jks out.apk`.
4. A copy with a different signature cannot be installed over the original: back up your data,
   `adb uninstall app.emuvo.emulator`, then `adb install-multiple *.apk`.

The previews of PSP games in the library then play with your library. Emuvo permits modifying the
app for your own use in this way and reverse engineering it for debugging such modifications
(LGPL-2.1 section 6).

If you did not receive this source with the app, write to support@emuvo.app: Emuvo sends it (for at
least three years after the last distribution of the version, LGPL-2.1 section 6(c)) at no more than
the cost of sending it.
