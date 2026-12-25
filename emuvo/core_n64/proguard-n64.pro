# libmbn64.so (tools/ps2front, MB_N64=1) finds N64Retro's natives by their JNI names and calls its
# callbacks (onStarted, onEnded, onRumble) by name.
-keep class app.emuvo.n64.N64Retro { *; }
