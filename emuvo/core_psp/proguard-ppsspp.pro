# PPSSPP's Android engine (core_psp): libppsspp_jni.so calls its Java side by name
# (PpssppActivity / NativeActivity methods such as getNativeCrashHistory, NativeApp, the audio,
# camera, location and input classes), and MbPspActivity is started by name. In a minified build
# R8 removed getNativeCrashHistory and the engine aborted at start ("JNI DETECTED ERROR: no
# non-static method ... getNativeCrashHistory", job 1122-1845m): keep it all as it is.
-keep class org.ppsspp.ppsspp.** { *; }
-keepclassmembers class org.ppsspp.ppsspp.** { *; }
-dontwarn org.ppsspp.ppsspp.**
