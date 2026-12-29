# Turnip for PS2

`turnip-axfl3-012-android.zip`: the open Vulkan driver for Qualcomm Adreno GPUs (Mesa 27.0.0-devel, MIT) with
ARMSX2's changes for its PS2 renderer, as published by its authors:
https://github.com/bmdhacks/armsx2-turnip/releases/tag/axfl3-012
(source commit cc5337883e406771e0172ff32e2df22fdc926bf8, Mesa's licence applies unchanged, docs/license.rst there).
sha256 `ae055b9936da6292eccdfe3d0b03e35f37ebe0b5916045637835d84d5358eee6`, checked by build-ps2front.sh.

It is used inside Emuvo's PS2 process only; the phone's own driver is not touched. mbps2.cpp opens it
through libadrenotools (../adrenotools, BSD-2-Clause, the copy ARMSX2 3.1 keeps) on Adreno 600-899 with
Android 10+, and uses the phone's driver when it does not open or did not get through its first pictures twice.
`adb shell setprop debug.emuvo.ps2.driver system` keeps the phone's driver (comparisons).
