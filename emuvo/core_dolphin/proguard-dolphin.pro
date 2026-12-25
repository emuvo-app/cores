# Dolphin's engine (libdolphinmain.so) looks up its Java classes, methods and fields by name
# (Source/Android/jni/AndroidCommon/IDCache.cpp): keep Dolphin's code as it is.
-keep class org.dolphinemu.dolphinemu.** { *; }
-dontwarn org.dolphinemu.dolphinemu.**
# referenced in Dolphin's JNI_OnLoad (Dolphin's own proguard-rules.pro)
-keep class androidx.core.util.Pair {
    <init>(java.lang.Object, java.lang.Object);
}
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
