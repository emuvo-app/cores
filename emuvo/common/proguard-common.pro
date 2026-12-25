# GameRef / settings are read and written with Gson by field name
-keep class app.emuvo.common.RetroSettings { *; }
-keep class app.emuvo.common.GamepadBindings$* { *; }
# Core options: saved with Gson by field name (<core>.json: the user's values, read again after an
# update) and filled from the core probe's JSON (coreprobe.c names the fields): names kept
-keep class app.emuvo.common.CoreOptions { *; }
-keep class app.emuvo.common.CoreOptions$* { *; }
