LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := apkvfs
LOCAL_SRC_FILES := apkvfs.c
LOCAL_CFLAGS := -O2 -Wall -Wextra -Werror -Wno-unused-parameter
LOCAL_LDLIBS := -ldl
include $(BUILD_SHARED_LIBRARY)
