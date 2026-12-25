# LibretroDroid is called from native code (JNI callbacks)
-keep class com.swordfish.libretrodroid.** { *; }
# JNI entry points of this module's libraries
-keep class app.emuvo.retro.GlShim { native <methods>; }
-keep class app.emuvo.retro.CoreProbeService { native <methods>; }
