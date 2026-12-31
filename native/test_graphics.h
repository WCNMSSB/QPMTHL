// Test fixture only. Android builds of the adapter link directly to the NDK.
#pragma once
#ifdef __ANDROID__
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#else
typedef void *EGLContext;
#define GL_EXTENSIONS 0x1F03
#define GL_RGBA8 0x8058
#define GL_SRGB8_ALPHA8 0x8C43
EGLContext eglGetCurrentContext(void);
const unsigned char *glGetString(unsigned);
unsigned char glIsEnabled(unsigned);
void glDisable(unsigned);
void glEnable(unsigned);
#endif
typedef struct {
    const char *extensions;
    unsigned enabled, disables, enables;
} TestGL;
void set_test_context(TestGL *state);
