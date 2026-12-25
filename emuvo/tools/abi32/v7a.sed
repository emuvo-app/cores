# (2026-12-22, 32-bit stage 4) build-cores.sh's arm64-only build arms rewritten for 32-bit ARM (tools/abi32/v7a-arms.sh)
s#"\$ABI" = arm64-v8a \]#"$ABI" = "$ABI" ]#g
s#--overlay-triplets="\$ROOT/tools/cores/openrct2/triplets"#--overlay-triplets="$ROOT/tools/abi32/triplets"#g
s#--triplet arm64-android --x-install-root#--triplet arm-neon-android-api23 --overlay-triplets="$ROOT/tools/abi32/triplets" --x-install-root#g
s#arm64-android-api23#arm-neon-android-api23#g
s#VCPKG_TARGET_TRIPLET=arm64-android #VCPKG_TARGET_TRIPLET=arm-neon-android-api23 #g
s#aarch64-linux-android\$API#armv7a-linux-androideabi$API#g
s#aarch64-linux-android#arm-linux-androideabi#g
s#android-arm64#android-arm#g
s#PLATFORM=arm64 #PLATFORM=arm #g
s#cpu=aarch64#cpu=arm#g
s#aarch64-android-opt#arm-android-opt#g
# openMSX: libtheora's ARM assembly does not assemble with clang (tools/abi32/openmsx-v7a.py)
s#python3 "\$ROOT/tools/cores/openmsx/api23.py" "\$src" >&2 || return 1#& ; python3 "$ROOT/tools/abi32/openmsx-v7a.py" "$src" >\&2 || return 1#
# KiriKiri: simde calls roundevenf, which 32-bit bionic has not (rintf rounds half to even in the default mode)
/^    krkrsdl2)/,/;;$/s#-DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2#-DCMAKE_POLICY_VERSION_MINIMUM=3.5 "-DCMAKE_C_FLAGS=-Dsimde_math_roundevenf=__builtin_rintf -Dsimde_math_roundeven=__builtin_rint" "-DCMAKE_CXX_FLAGS=-Dsimde_math_roundevenf=__builtin_rintf -Dsimde_math_roundeven=__builtin_rint" >\&2#
# OpenAL Soft 1.25.2 (Aleph One, Vanilla Conquer): on 32-bit ARM clang's function-effects check fails its mixers
# (its own -Werror=function-effects comes after any flag given: the check itself is switched off)
s#cmake -S "\$ds/openal-soft" -B "\$ds/openal-soft/build-a" "\${tc\[@\]}"#& -DHAVE_WFUNCTION_EFFECTS=OFF#
