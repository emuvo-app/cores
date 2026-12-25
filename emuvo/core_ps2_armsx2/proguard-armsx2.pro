# libmbps2.so (tools/ps2front) finds Ps2Retro's natives by their JNI names and calls its callbacks
# (onStarted, onEnded, onRumble) by name.
-keep class app.emuvo.armsx2.Ps2Retro { *; }
