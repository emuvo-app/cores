LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
# reads an emulator core's full option list (categories, descriptions, value names) without a game
LOCAL_MODULE := mbcoreprobe
LOCAL_SRC_FILES := coreprobe.c
LOCAL_LDLIBS := -ldl -llog
include $(BUILD_SHARED_LIBRARY)
