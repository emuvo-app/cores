# Flycast's engine (libflycast.so) calls its Java side by name (Android.cpp, android_input.cpp,
# android_storage.h, i18n.cpp, http_client.h: methods of the registered activity, Emulator,
# AudioBackend, InputDeviceManager, AndroidStorage, FileInfo, LocaleUtils, HttpClient, SipEmulator)
# and the Android Game SDK's Swappy finds com.google.androidgamesdk.* by name: keep them as they are
# (Flycast's own proguard-rules.pro keeps com.flycast.**).
-keep class com.flycast.** { *; }
-keepclassmembers class com.flycast.** { *; }
-keep class com.google.androidgamesdk.** { *; }
-dontwarn com.flycast.**
-dontwarn com.google.androidgamesdk.**
# httpclient5 / slf4j (Flycast's HttpClient for RetroAchievements and online features)
-dontwarn org.apache.hc.**
-dontwarn org.slf4j.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
-dontwarn org.brotli.**
-dontwarn org.conscrypt.**
