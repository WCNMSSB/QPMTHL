// Connect 10.6.6 samples the encoded video directly into both eye targets.
// Tell the compositor these are sRGB bytes, without encoding them twice.
// This is included in quest_xr.c; all video state is protected by stereo_lock.
#if defined(__ANDROID__) || defined(QPH_HOST_GL)
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#else
#include "test_graphics.h"
#endif
#define SRGB_WRITE_EXT 0x8DB9

typedef struct {
    XrSwapchain chain[2];
    EGLContext context[2], restore;
    unsigned ready;
    bool logged;
} VideoColor;
static VideoColor video;

static void finish_color_locked(void) {
    video.ready = 0;
    // A release or error callback on another thread must not change its GL
    // state. Retry on the rendering context when we next see it.
    if (video.restore && eglGetCurrentContext() == video.restore) {
        glEnable(SRGB_WRITE_EXT);
        video.restore = NULL;
    }
}

static void reset_color_locked(void) {
    finish_color_locked();
    video = (VideoColor){0};
}

static bool write_control_available(void) {
    const char *list = (const char *)glGetString(GL_EXTENSIONS);
    static const char name[] = "GL_EXT_sRGB_write_control";
    if (!list) return false;
    for (const char *p = list; (p = strstr(p, name)); p += sizeof(name) - 1) {
        char end = p[sizeof(name) - 1];
        if ((p == list || p[-1] == ' ') && (!end || end == ' ')) return true;
    }
    return false;
}

static bool srgb_available(XrSession session) {
    uint32_t count = 0;
    if (!real_xrEnumerateSwapchainFormats ||
        real_xrEnumerateSwapchainFormats(session, 0, &count, NULL) != XR_SUCCESS ||
        !count || count > 256) return false;
    int64_t formats[256];
    if (real_xrEnumerateSwapchainFormats(session, 256, &count, formats) != XR_SUCCESS ||
        count > 256) return false;
    for (uint32_t i = 0; i < count; i++)
        if (formats[i] == GL_SRGB8_ALPHA8) return true;
    return false;
}

XrResult xrCreateSwapchain(XrSession session, const XrSwapchainCreateInfo *info,
                           XrSwapchain *swapchain) {
    REQUIRE(xrCreateSwapchain);
    if (!info) return XR_ERROR_VALIDATION_FAILURE;
    const XrBaseInStructure *ext = info->next;
    XrSwapchainCreateInfo copy = *info;
    bool hint = ext && ext->type == CONNECT_SWAPCHAIN_TYPE;
    if (hint) copy.next = ext->next;
    // The independent cylinder has no such private hint. Neither that panel
    // nor generic RGBA8 targets are eligible, even at the same resolution.
    bool eye = hint && swapchain && info->type == XR_TYPE_SWAPCHAIN_CREATE_INFO &&
        info->format == GL_RGBA8 && info->arraySize == 1 && info->faceCount == 1 &&
        info->mipCount == 1 && info->width && info->height &&
        (info->usageFlags & XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT);
    pthread_mutex_lock(&stereo_lock);
    eye = eye && session && session == xr.session && (!video.chain[0] || !video.chain[1]);
    pthread_mutex_unlock(&stereo_lock);

    EGLContext ctx = eye ? eglGetCurrentContext() : NULL;
    if (ctx && write_control_available() && srgb_available(session))
        copy.format = GL_SRGB8_ALPHA8;
    XrResult rc = real_xrCreateSwapchain(session, &copy, swapchain);
    if (copy.format != info->format && (rc == XR_ERROR_SWAPCHAIN_FORMAT_UNSUPPORTED ||
        rc == XR_ERROR_FEATURE_UNSUPPORTED || rc == XR_ERROR_VALIDATION_FAILURE)) {
        copy.format = info->format;
        rc = real_xrCreateSwapchain(session, &copy, swapchain);
    }
    if (eye && rc == XR_SUCCESS) {
        pthread_mutex_lock(&stereo_lock);
        if (session == xr.session) {
            unsigned i = video.chain[0] ? 1 : 0;
            if (!video.chain[i]) {
                video.chain[i] = *swapchain;
                video.context[i] = copy.format == GL_SRGB8_ALPHA8 ? ctx : NULL;
                video.logged = false;
            }
        }
        pthread_mutex_unlock(&stereo_lock);
    }
    LOG("xrCreateSwapchain %ux%u format=%lld, private hint removed=%d, result=%d",
        copy.width, copy.height, (long long)copy.format, hint, rc);
    return rc;
}

XrResult xrWaitSwapchainImage(XrSwapchain chain, const XrSwapchainImageWaitInfo *info) {
    REQUIRE(xrWaitSwapchainImage);
    XrResult rc = real_xrWaitSwapchainImage(chain, info);
    pthread_mutex_lock(&stereo_lock);
    unsigned bit = chain && chain == video.chain[0] ? 1 : chain && chain == video.chain[1] ? 2 : 0;
    // Stock RenderLayer waits on both eyes, draws both, then releases both.
    // Bound the write change to that shared drawing interval. A timeout is
    // positive but is not XR_SUCCESS and must never enable the conversion.
    if (video.restore || !bit || rc != XR_SUCCESS || (video.ready & bit))
        finish_color_locked();
    if (bit && rc == XR_SUCCESS && !video.restore && video.context[0] &&
        video.context[0] == video.context[1] && video.context[0] == eglGetCurrentContext()) {
        video.ready |= bit;
        if (video.ready == 3) {
            bool enabled = glIsEnabled(SRGB_WRITE_EXT);
            if (enabled) {
                glDisable(SRGB_WRITE_EXT);
                video.restore = video.context[0];
            }
            if (!video.logged) {
                LOG("video sRGB: paired draw, prior write=%d", enabled);
                video.logged = true;
            }
        }
    } else {
        video.ready = 0;
    }
    pthread_mutex_unlock(&stereo_lock);
    return rc;
}

XrResult xrReleaseSwapchainImage(XrSwapchain chain, const XrSwapchainImageReleaseInfo *info) {
    REQUIRE(xrReleaseSwapchainImage);
    pthread_mutex_lock(&stereo_lock);
    // Restore before calling the runtime, including when release will fail.
    finish_color_locked();
    pthread_mutex_unlock(&stereo_lock);
    return real_xrReleaseSwapchainImage(chain, info);
}

XrResult xrDestroySwapchain(XrSwapchain chain) {
    REQUIRE(xrDestroySwapchain);
    XrResult rc = real_xrDestroySwapchain(chain);
    pthread_mutex_lock(&stereo_lock);
    for (int i = 0; i < 2; ++i) {
        if (!chain || video.chain[i] != chain) continue;
        finish_color_locked();
        if (rc == XR_SUCCESS) {
            video.chain[i] = XR_NULL_HANDLE;
            video.context[i] = NULL;
        }
    }
    pthread_mutex_unlock(&stereo_lock);
    return rc;
}
