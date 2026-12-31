// Optional headless Mesa test. It uses real GLES rendering and only mocks the XR runtime.
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#undef NDEBUG
#include <assert.h>
#include "openxr/openxr.h"
#include "test_stereo.h"

static GLuint shader(GLenum type, const char *text) {
    GLuint object = glCreateShader(type);
    glShaderSource(object, 1, &text, NULL);
    glCompileShader(object);
    GLint ok;
    glGetShaderiv(object, GL_COMPILE_STATUS, &ok);
    assert(ok);
    return object;
}

static void draw(int dark, int mid, int bright) {
    glDrawArrays(GL_TRIANGLES, 0, 3);
    GLubyte rgba[4] = {0};
    glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    assert(glGetError() == GL_NO_ERROR);
    printf("RGBA readback %u %u %u %u\n", rgba[0], rgba[1], rgba[2], rgba[3]);
    fflush(stdout);
    assert(abs(rgba[0] - dark) <= 1 && abs(rgba[1] - mid) <= 1 &&
           abs(rgba[2] - bright) <= 1 && rgba[3] == 170);
}

int main(void) {
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    assert(eglInitialize(display, NULL, NULL));
    const EGLint config[] = { EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE,
        EGL_OPENGL_ES3_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE };
    const EGLint attr[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    const EGLint size[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
    EGLConfig fmt;
    EGLint n = 0;
    assert(eglChooseConfig(display, config, &fmt, 1, &n) && n == 1);
    EGLContext ctx = eglCreateContext(display, fmt, EGL_NO_CONTEXT, attr);
    EGLSurface surface = eglCreatePbufferSurface(display, fmt, size);
    assert(ctx && surface && eglMakeCurrent(display, surface, surface, ctx));
    printf("GLES renderer: %s\n", glGetString(GL_RENDERER));
    assert(strstr((const char *)glGetString(GL_EXTENSIONS), "GL_EXT_sRGB_write_control"));

    void *lib = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    assert(lib);
    TestColor *(*mock)(void) = (TestColor *(*)(void))dlsym(lib, "mock_color");
    assert(mock);
    TestColor *m = mock();
    *m = (TestColor){ .active = XR_TRUE, .advertise = XR_TRUE, .last = 100 };
    XrSessionCreateInfo ci = { .type = XR_TYPE_SESSION_CREATE_INFO, .systemId = 2 };
    XrSession session;
    assert(xrCreateSession((XrInstance)1, &ci, &session) == XR_SUCCESS);
    XrBaseInStructure hint = { .type = (XrStructureType)1200006083 };
    XrSwapchainCreateInfo sc = { .type = XR_TYPE_SWAPCHAIN_CREATE_INFO, .next = &hint,
        .usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT | XR_SWAPCHAIN_USAGE_SAMPLED_BIT,
        .format = GL_RGBA8, .arraySize = 1, .faceCount = 1, .mipCount = 1, .sampleCount = 1,
        .width = 1728, .height = 1728 };
    XrSwapchain eyes[2];
    for (int i = 0; i < 2; ++i) {
        assert(xrCreateSwapchain(session, &sc, &eyes[i]) == XR_SUCCESS);
        assert(m->format == GL_SRGB8_ALPHA8);
    }
    GLuint fbo, tex, program = glCreateProgram();
    GLuint vert = shader(GL_VERTEX_SHADER, "#version 300 es\n"
        "void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); gl_Position=vec4(p*2.-1.,0.,1.); }");
    GLuint frag = shader(GL_FRAGMENT_SHADER, "#version 300 es\nprecision highp float; out vec4 rgb;"
        "void main(){ rgb=vec4(27.,128.,221.,170.)/255.; }");
    glAttachShader(program, vert);
    glAttachShader(program, frag);
    glLinkProgram(program);
    GLint ok;
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    assert(ok);
    glUseProgram(program);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexStorage2D(GL_TEXTURE_2D, 1, (GLenum)m->format, 1, 1);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    assert(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE);
    glDisable(GL_DITHER);
    glViewport(0, 0, 1, 1);
    glEnable(0x8DB9);
    XrSwapchainImageWaitInfo wi = { .type = XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO, .timeout = 33 };
    XrSwapchainImageReleaseInfo ri = { .type = XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO };
    draw(92, 188, 239);
    assert(xrWaitSwapchainImage(eyes[0], &wi) == XR_SUCCESS);
    draw(92, 188, 239);
    assert(xrWaitSwapchainImage(eyes[1], &wi) == XR_SUCCESS);
    draw(27, 128, 221);
    for (int i = 0; i < 2; ++i) {
        assert(xrReleaseSwapchainImage(eyes[i], &ri) == XR_SUCCESS);
        draw(92, 188, 239);
        assert(xrDestroySwapchain(eyes[i]) == XR_SUCCESS);
    }
    assert(xrDestroySession(session) == XR_SUCCESS);
    dlclose(lib);
    glDeleteTextures(1, &tex);
    glDeleteFramebuffers(1, &fbo);
    glDeleteProgram(program);
    glDeleteShader(vert);
    glDeleteShader(frag);
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroySurface(display, surface);
    eglDestroyContext(display, ctx);
    eglTerminate(display);
    puts("PASS actual GLES writes, unchanged alpha and restoration");
    return 0;
}
