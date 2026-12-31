// Exercise the actual adapter against the XR/EGL/GLES test fixtures.
#include "test_graphics.h"

static void test_color(void) {
    void *loader = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    assert(loader);
    TestColor *(*get)(void) = (TestColor *(*)(void))dlsym(loader, "mock_color");
    assert(get);
    TestColor *m = get();
    *m = (TestColor){ .active = XR_TRUE, .advertise = XR_TRUE, .last = 100 };
    TestGL gl = { .enabled = 1 }, other = { .enabled = 1 };
    XrInstance instance = (XrInstance)1;
    XrSessionCreateInfo ci = { .type = XR_TYPE_SESSION_CREATE_INFO, .systemId = 2 };
    XrSession session;
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    XrBaseInStructure hint = { .type = (XrStructureType)1200006083 };
    XrSwapchainCreateInfo sc = { .type = XR_TYPE_SWAPCHAIN_CREATE_INFO, .next = &hint,
        .usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT | XR_SWAPCHAIN_USAGE_SAMPLED_BIT,
        .format = GL_RGBA8, .arraySize = 1, .faceCount = 1, .mipCount = 1, .sampleCount = 1,
        .width = 1728, .height = 1728 };
    XrSwapchain l, r, panel;
    XrSwapchainImageWaitInfo wi = { .type = XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO, .timeout = 33 };
    XrSwapchainImageReleaseInfo ri = { .type = XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO };
    XrFrameEndInfo frame = { .type = XR_TYPE_FRAME_END_INFO };
    PFN_xrVoidFunction fn;
    assert(xrGetInstanceProcAddr(instance,"xrWaitSwapchainImage",&fn) == XR_SUCCESS);
#define CREATE(c, fmt) do { \
    assert(xrCreateSwapchain(session, &sc, &(c)) == XR_SUCCESS && m->format == (fmt)); \
} while (0)
#define DROP(c) assert(xrDestroySwapchain(c) == m->destroy)
#define WAIT(c) assert(((PFN_xrWaitSwapchainImage)fn)(c, &wi) == m->wait)
#define RELEASE(c) assert(xrReleaseSwapchainImage(c, &ri) == m->release)
    set_test_context(NULL);
    CREATE(l, GL_RGBA8); DROP(l);
    set_test_context(&gl);
    CREATE(l, GL_RGBA8); DROP(l);
    gl.extensions = "GL_EXT_sRGB_write_control_2 xGL_EXT_sRGB_write_control";
    CREATE(l, GL_RGBA8); DROP(l);
    gl.extensions = "GL_other GL_EXT_sRGB_write_control GL_last";
    m->advertise = XR_FALSE;
    CREATE(l, GL_RGBA8); DROP(l);
    m->advertise = XR_TRUE;
    m->enumerate = XR_ERROR_RUNTIME_FAILURE;
    CREATE(l, GL_RGBA8); DROP(l);
    m->enumerate = XR_SUCCESS;
    m->create = XR_ERROR_SESSION_LOST;
    unsigned attempts = m->creates;
    assert(xrCreateSwapchain(session, &sc, &l) == XR_ERROR_SESSION_LOST && m->creates == attempts+1);
    m->create = XR_SUCCESS;
    sc.usageFlags = XR_SWAPCHAIN_USAGE_SAMPLED_BIT;
    CREATE(l, GL_RGBA8); DROP(l);
    sc.usageFlags |= XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT;
    sc.next = NULL;
    CREATE(l, GL_RGBA8); DROP(l);
    sc.format = GL_SRGB8_ALPHA8;
    CREATE(panel, GL_SRGB8_ALPHA8);
    sc.next = &hint;
    sc.format = GL_RGBA8;
    CREATE(l, GL_SRGB8_ALPHA8);
    assert(sc.next == &hint && sc.format == GL_RGBA8);
    m->reject = XR_TRUE;
    attempts = m->creates;
    CREATE(r, GL_RGBA8);
    assert(m->creates == attempts+2);
    WAIT(l); WAIT(r); RELEASE(l); RELEASE(r);
    assert(gl.disables == 0 && gl.enables == 0);
    DROP(r);
    m->reject = XR_FALSE;
    CREATE(r, GL_SRGB8_ALPHA8);
    WAIT(panel); RELEASE(panel);
    WAIT(l);
    m->wait = XR_TIMEOUT_EXPIRED;
    WAIT(r);
    m->wait = XR_SUCCESS;
    WAIT(r); assert(gl.enabled && !gl.disables); RELEASE(r);
    WAIT(l); WAIT(panel); WAIT(r); assert(gl.enabled); RELEASE(panel);
    WAIT(l); assert(gl.enabled); WAIT(r);
    assert(!gl.enabled && gl.disables == 1 && !gl.enables);
    RELEASE(l); assert(gl.enabled && gl.enables == 1);
    RELEASE(r); assert(gl.enables == 1);
    gl.enabled = 0;
    WAIT(r); WAIT(l); RELEASE(r); RELEASE(l);
    assert(!gl.enabled && gl.disables == 1 && gl.enables == 1);
    gl.enabled = 1;
    WAIT(r); WAIT(l); assert(!gl.enabled);
    m->release = XR_ERROR_RUNTIME_FAILURE;
    RELEASE(r); assert(gl.enabled);
    m->release = XR_SUCCESS;
    WAIT(l); WAIT(r);
    assert(!gl.enabled);
    assert(xrEndFrame(session, &frame) == XR_ERROR_SESSION_LOST);
    assert(gl.enabled);
    WAIT(l); set_test_context(&other); WAIT(r);
    assert(other.enabled && !other.disables && gl.enabled);
    set_test_context(&gl); WAIT(l); WAIT(r); assert(!gl.enabled);
    set_test_context(&other); RELEASE(l);
    assert(other.enabled && !other.enables && !gl.enabled);
    set_test_context(&gl); RELEASE(r); assert(gl.enabled);
    WAIT(l); WAIT(r); assert(!gl.enabled);
    m->destroy = XR_ERROR_RUNTIME_FAILURE;
    DROP(r); assert(gl.enabled);
    m->destroy = XR_SUCCESS;
    WAIT(l); WAIT(r); assert(!gl.enabled);
    DROP(r); assert(gl.enabled);
    WAIT(l); WAIT(r); assert(gl.enabled);
    CREATE(r, GL_SRGB8_ALPHA8); WAIT(l); WAIT(r);
    assert(!gl.enabled);
    assert(xrDestroySession(session) == XR_SUCCESS);
    assert(gl.enabled && gl.disables == gl.enables);
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    WAIT(l); WAIT(r); assert(gl.enabled);
    assert(xrDestroySession(session) == XR_SUCCESS);
    m->active = XR_FALSE;
    set_test_context(NULL);
    dlclose(loader);
    puts("PASS video sRGB: both eyes only, panel, format fallback, timeout, context and state recovery");
#undef CREATE
#undef DROP
#undef WAIT
#undef RELEASE
}
