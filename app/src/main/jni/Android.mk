LOCAL_PATH := $(call my-dir)
ZSTD := $(LOCAL_PATH)/../../../../third_party/zstd/lib

# zstd's decompressor (common + decompress), in C: the x86-64 assembly is left out.
include $(CLEAR_VARS)
LOCAL_MODULE := zstd_decompress
LOCAL_SRC_FILES := $(wildcard $(ZSTD)/common/*.c) $(wildcard $(ZSTD)/decompress/*.c)
LOCAL_EXPORT_C_INCLUDES := $(ZSTD)
LOCAL_CFLAGS := -O3 -DZSTD_DISABLE_ASM
include $(BUILD_STATIC_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := apkzdb
LOCAL_SRC_FILES := apkzdb.c
LOCAL_CFLAGS := -O2 -Wall -Wextra -Werror -Wno-unused-parameter
LOCAL_STATIC_LIBRARIES := zstd_decompress
# Only the JNI function is exported, not zstd's.
LOCAL_LDFLAGS := -Wl,--exclude-libs,ALL
LOCAL_LDLIBS := -ldl
include $(BUILD_SHARED_LIBRARY)
