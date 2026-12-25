# Relinking libmbarchive.so with a modified 7-Zip (LGPL-2.1, section 6)

`libmbarchive.so` links 7-Zip 25.01 (LGPL-2.1-or-later; the RAR decoder also under the unRAR restriction) statically.
Two files of that library are Emuvo's own and are given here as object files: `arm64-v8a/mbsevenzip.o` and
`arm64-v8a/mbarchive-jni.o`. You may modify 7-Zip for your own use, link the library again and debug such modifications.

    ANDROID_NDK_HOME=<ndk> bash tools/licence/relink-7zip/relink.sh work out [your-7zip-tree]

Then put `out/libmbarchive.so` into the APK in place of `lib/arm64-v8a/libmbarchive.so` and sign the APK with your own key.
The object files may be used, copied and linked for this purpose; no other rights are granted.
