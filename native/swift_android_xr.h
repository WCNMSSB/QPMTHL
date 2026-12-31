#ifndef QPH_SWIFT_ANDROID_XR_H
#define QPH_SWIFT_ANDROID_XR_H
#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#define XR_USE_TIMESPEC
#include <jni.h>
#include <time.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <stdbool.h>
#include "openxr_platform.h"

typedef struct {
    jobject activity;
    XrInstance instance;
    XrSystemId system;
    XrSession session;
    bool local_floor;
} AndroidXR;

bool android_xr_open(JNIEnv *env,jobject activity,AndroidXR *xr,bool headless);
bool android_xr_open_timed(JNIEnv *env,jobject activity,AndroidXR *xr);
void android_xr_close(JNIEnv *env,AndroidXR *xr);
int64_t xr_millis(void);
#endif
