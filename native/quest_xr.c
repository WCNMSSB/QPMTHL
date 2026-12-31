#define _POSIX_C_SOURCE 200809L
// App-private OpenXR 1.0 adapter for PICO Connect 10.6.6 on Quest 3.
// All device and session state comes from the real Android runtime.
#include "openxr/openxr.h"
#include <dlfcn.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef __ANDROID__
#include <android/log.h>
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "QPH-XR", __VA_ARGS__)
#else
#define LOG(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#endif

#define XR_SYMBOL(name) static PFN_##name real_##name;
#include "symbols.inc"
#undef XR_SYMBOL

static pthread_once_t once = PTHREAD_ONCE_INIT;

static void resolve(void) {
    // The Android linker searches the APK's classloader namespace. No runtime override.
    void *handle = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        LOG("Khronos loader unavailable: %s", dlerror());
        return;
    }
#define XR_SYMBOL(name) real_##name = (PFN_##name)dlsym(handle, #name);
#include "symbols.inc"
#undef XR_SYMBOL
    LOG("loader opened, xrGetInstanceProcAddr=%s", real_xrGetInstanceProcAddr ? "found" : "missing");
}

#define REQUIRE(name) do { \
    pthread_once(&once, resolve); \
    if (!real_##name) { LOG("missing " #name); return XR_ERROR_INITIALIZATION_FAILED; } \
} while (0)

#include "forward.inc"
#include "connect_body.h"

// Connect obtains this function through GIPA before enumerating extensions.
// Keep the original JavaVM, Context and next chain alive in the caller.
static XrResult initialize_android(const XrLoaderInitInfoBaseHeaderKHR *info) {
    REQUIRE(xrGetInstanceProcAddr);
    PFN_xrVoidFunction fn = NULL;
    XrResult rc = real_xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR", &fn);
    if (XR_FAILED(rc)) return rc;
    if (!fn) return XR_ERROR_FUNCTION_UNSUPPORTED;
    rc = ((PFN_xrInitializeLoaderKHR)fn)(info);
    LOG("xrInitializeLoaderKHR=%d", rc);
    return rc;
}

XrResult xrGetInstanceProcAddr(XrInstance instance, const char *name, PFN_xrVoidFunction *fn) {
    REQUIRE(xrGetInstanceProcAddr);
    if (!name || !fn) return XR_ERROR_VALIDATION_FAILURE;
    *fn = NULL;
    if (instance && body_proc(name, fn)) return XR_SUCCESS;
    XrResult rc = real_xrGetInstanceProcAddr(instance, name, fn);
    if (XR_FAILED(rc)) {
        if (strstr(name, "PICO") || strstr(name, "BD") || !instance)
            LOG("%s unavailable (%d)", name, rc);
        return rc;
    }
    if (!*fn) return XR_ERROR_FUNCTION_UNSUPPORTED;
    if (!strcmp(name, "xrInitializeLoaderKHR")) *fn = (PFN_xrVoidFunction)initialize_android;
#define XR_SYMBOL(id) if (real_##id && !strcmp(name, #id)) *fn = (PFN_xrVoidFunction)id;
#include "symbols.inc"
#undef XR_SYMBOL
    return rc;
}

// Connect includes EXT_eye_gaze_interaction even when it is absent. Other
// optional names are normally prefiltered by Connect itself. Retain unknown
// requirements so unsupported mandatory extensions still cause a native error.
static bool optional(const char *name) {
    static const char *const names[] = {
        "XR_EXT_eye_gaze_interaction", "XR_EXT_hand_tracking",
        "XR_FB_composition_layer_alpha_blend", "XR_FB_composition_layer_image_layout",
        "XR_FB_composition_layer_settings", "XR_FB_display_refresh_rate",
        "XR_BD_controller_interaction", "XR_BD_composition_layer_settings",
        "XR_BD_body_tracking", "XR_BD_motion_tracking",
        "XR_PICO_body_tracking", "XR_PICO_configs_ext", "XR_PICO_controller_interaction",
        "XR_PICO_eye_tracking", "XR_PICO_hand_tracking"
    };
    for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); ++i)
        if (!strcmp(name, names[i])) return true;
    return false;
}

// The Android loader used by this private service supports one live instance.
// Publish only the extensions actually enabled by a successful creation.
enum {
    CYLINDER = 1, LOCAL_FLOOR = 2, LAYER_SETTINGS = 4,
    ALPHA_BLEND = 8, EYE_GAZE = 16, HAND_TRACKING = 32, HEAD_CLOCK = 64
};
static unsigned enabled_features;

static unsigned feature(const char *name) {
    if (!strcmp(name, XR_KHR_COMPOSITION_LAYER_CYLINDER_EXTENSION_NAME)) return CYLINDER;
    if (!strcmp(name, XR_EXT_LOCAL_FLOOR_EXTENSION_NAME)) return LOCAL_FLOOR;
    if (!strcmp(name, XR_FB_COMPOSITION_LAYER_SETTINGS_EXTENSION_NAME)) return LAYER_SETTINGS;
    if (!strcmp(name, XR_FB_COMPOSITION_LAYER_ALPHA_BLEND_EXTENSION_NAME)) return ALPHA_BLEND;
    if (!strcmp(name, XR_EXT_EYE_GAZE_INTERACTION_EXTENSION_NAME)) return EYE_GAZE;
    if (!strcmp(name, XR_EXT_HAND_TRACKING_EXTENSION_NAME)) return HAND_TRACKING;
    if (!strcmp(name, "XR_KHR_convert_timespec_time")) return HEAD_CLOCK;
    return 0;
}

static XrResult create_instance(const XrInstanceCreateInfo *info, XrInstance *instance) {
    XrResult rc = real_xrCreateInstance(info, instance);
    if (rc == XR_SUCCESS) {
        body_instance(*instance);
        unsigned features = 0;
        for (uint32_t i = 0; i < info->enabledExtensionCount; ++i)
            features |= feature(info->enabledExtensionNames[i]);
        __atomic_store_n(&enabled_features, features, __ATOMIC_RELEASE);
    }
    return rc;
}

XrResult xrCreateInstance(const XrInstanceCreateInfo *input, XrInstance *instance) {
    REQUIRE(xrCreateInstance);
    if (!input || !instance || (input->enabledExtensionCount && !input->enabledExtensionNames))
        return XR_ERROR_VALIDATION_FAILURE;
    if (input->enabledApiLayerCount || !input->enabledExtensionCount)
        return create_instance(input, instance);
    if (input->enabledExtensionCount > UINT32_MAX - 3) return XR_ERROR_LIMIT_REACHED;
    REQUIRE(xrEnumerateInstanceExtensionProperties);
    uint32_t count = 0;
    XrResult rc = real_xrEnumerateInstanceExtensionProperties(NULL, 0, &count, NULL);
    if (XR_FAILED(rc)) return rc;
    XrExtensionProperties *properties = calloc(count ? count : 1, sizeof(*properties));
    const char **names = calloc(input->enabledExtensionCount + 3, sizeof(*names));
    if (!properties || !names) {
        free(properties);
        free(names);
        return XR_ERROR_OUT_OF_MEMORY;
    }
    for (uint32_t i = 0; i < count; i++) properties[i].type = XR_TYPE_EXTENSION_PROPERTIES;
    if (count) {
        uint32_t capacity = count;
        rc = real_xrEnumerateInstanceExtensionProperties(NULL, capacity, &count, properties);
        if (XR_FAILED(rc)) goto cleanup;
        if (count > capacity) { rc = XR_ERROR_SIZE_INSUFFICIENT; goto cleanup; }
    }
    XrInstanceCreateInfo copy = *input;
    copy.enabledExtensionNames = names;
    copy.enabledExtensionCount = 0;
    for (uint32_t i = 0; i < input->enabledExtensionCount; ++i) {
        const char *name = input->enabledExtensionNames[i];
        if (!name) { rc = XR_ERROR_VALIDATION_FAILURE; goto cleanup; }
        bool keep = !optional(name);
        for (uint32_t j = 0; !keep && j < count; ++j)
            if (!strcmp(properties[j].extensionName, name)) keep = true;
        if (keep) names[copy.enabledExtensionCount++] = name;
        else LOG("omitting unavailable optional extension %s", name);
    }
    // RenderFrame submits a KHR cylinder for the performance panel, but 10.6.6
    // never requests its extension. Optional local floor is used below.
    unsigned added = 0;
    for (uint32_t j = 0; j < count; ++j) {
        const char *name = properties[j].extensionName;
        if (!(feature(name) & (CYLINDER | LOCAL_FLOOR | HEAD_CLOCK))) continue;
        uint32_t i = 0;
        while (i < copy.enabledExtensionCount && strcmp(names[i], name)) ++i;
        if (i == copy.enabledExtensionCount) {
            LOG("requesting available %s", name);
            names[copy.enabledExtensionCount++] = name;
            added++;
        }
    }
    rc = create_instance(&copy, instance);
    LOG("xrCreateInstance=%d, kept=%u/%u, added=%u", rc, copy.enabledExtensionCount - added,
        input->enabledExtensionCount, added);
cleanup:
    free(properties);
    free(names);
    return rc;
}

// InitializeSystem issues separate queries even if the optional extensions
// weren't enabled. Don't submit their output structures in that case.
XrResult xrGetSystemProperties(XrInstance instance, XrSystemId id, XrSystemProperties *properties) {
    REQUIRE(xrGetSystemProperties);
    XrBaseOutStructure *ext = properties ? properties->next : NULL;
    unsigned flags = __atomic_load_n(&enabled_features, __ATOMIC_ACQUIRE);
    XrBool32 *supported = NULL;
    if (ext && ext->type == XR_TYPE_SYSTEM_EYE_GAZE_INTERACTION_PROPERTIES_EXT && !(flags & EYE_GAZE))
        supported = &((XrSystemEyeGazeInteractionPropertiesEXT *)ext)->supportsEyeGazeInteraction;
    if (ext && ext->type == XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT && !(flags & HAND_TRACKING))
        supported = &((XrSystemHandTrackingPropertiesEXT *)ext)->supportsHandTracking;
    if (!supported) return real_xrGetSystemProperties(instance, id, properties);
    XrSystemProperties copy = { .type = properties->type, .next = ext->next };
    XrResult rc = real_xrGetSystemProperties(instance, id, &copy);
    if (rc == XR_SUCCESS) {
        copy.next = ext;
        *properties = copy;
        *supported = XR_FALSE;
    }
    return rc;
}

static bool pico_profile(const char *path) {
    return !strcmp(path, "/interaction_profiles/bytedance/pico4_controller") ||
           !strcmp(path, "/interaction_profiles/bytedance/pico4s_controller") ||
           !strcmp(path, "/interaction_profiles/bytedance/pico_neo3_controller");
}

#include "connect_grip.h"

// OpenXR can bind a boolean action to a float source. Leave conversion and
// threshold handling to the runtime. Touch has no app-visible right menu,
// battery or system-button inputs. Other profiles pass through unchanged.
static XrResult adapt_input(XrInstance instance, XrPath *binding, bool *keep) {
    char path[XR_MAX_PATH_LENGTH];
    uint32_t length;
    XrResult rc = real_xrPathToString(instance, *binding, sizeof(path), &length, path);
    if (XR_FAILED(rc)) return rc;
    const char *left = "/user/hand/left/input/";
    const char *right = "/user/hand/right/input/";
    const bool is_right = !strncmp(path, right, strlen(right));
    if (!is_right && strncmp(path, left, strlen(left))) return rc;
    char *input = path + strlen(is_right ? right : left);
    if (!strcmp(input, "system/click") || !strcmp(input, "battery/value") ||
        !strcmp(input, "select/click") || (is_right && !strcmp(input, "menu/click"))) {
        *keep = false;
    } else if (!strcmp(input, "trigger/click") || !strcmp(input, "squeeze/click")) {
        memcpy(strchr(input, '/') + 1, "value", sizeof("value"));
        return real_xrStringToPath(instance, path, binding);
    }
    return rc;
}

XrResult xrSuggestInteractionProfileBindings(XrInstance instance,
                     const XrInteractionProfileSuggestedBinding *suggestion) {
    REQUIRE(xrSuggestInteractionProfileBindings);
    REQUIRE(xrStringToPath);
    REQUIRE(xrPathToString);
    if (!suggestion || !suggestion->countSuggestedBindings || !suggestion->suggestedBindings)
        return XR_ERROR_VALIDATION_FAILURE;
    char profile[XR_MAX_PATH_LENGTH];
    uint32_t length;
    XrResult rc = real_xrPathToString(instance, suggestion->interactionProfile,
                                     sizeof(profile), &length, profile);
    if (XR_FAILED(rc)) return rc;
    if (!pico_profile(profile)) return real_xrSuggestInteractionProfileBindings(instance, suggestion);
    XrInteractionProfileSuggestedBinding copy = *suggestion;
    rc = real_xrStringToPath(instance, "/interaction_profiles/oculus/touch_controller",
                             &copy.interactionProfile);
    if (XR_FAILED(rc)) return rc;
    if (suggestion->countSuggestedBindings > UINT32_MAX - 2) return XR_ERROR_LIMIT_REACHED;
    XrActionSuggestedBinding *items = calloc(suggestion->countSuggestedBindings + 2, sizeof(*items));
    if (!items) return XR_ERROR_OUT_OF_MEMORY;
    copy.suggestedBindings = items;
    copy.countSuggestedBindings = 0;
    for (uint32_t i = 0; i < suggestion->countSuggestedBindings; ++i) {
        XrActionSuggestedBinding item = suggestion->suggestedBindings[i];
        bool keep = true;
        rc = adapt_input(instance, &item.binding, &keep);
        if (XR_FAILED(rc)) { free(items); return rc; }
        if (keep) items[copy.countSuggestedBindings++] = item;
    }
    rc = copy.countSuggestedBindings ? suggest_with_grip(instance, &copy, items)
                                     : XR_ERROR_PATH_UNSUPPORTED;
    LOG("%s -> Touch, submitted=%u/%u, result=%d", profile, copy.countSuggestedBindings,
        suggestion->countSuggestedBindings, rc);
    free(items);
    return rc;
}

static unsigned projection_logged;
static unsigned panel_warning;
static unsigned frame_warning;

// These numbers identify the exact private chains in 10.6.6, not new
// extensions for the runtime. Keep all other chains and caller storage intact.
#define CONNECT_SWAPCHAIN_TYPE ((XrStructureType)1200006083)
#define CONNECT_SUPER_RES_FIRST ((XrStructureType)1000397000)
#define CONNECT_SUPER_RES_SECOND ((XrStructureType)1000300001)

static void reset_color_locked(void);
#include "connect_stereo.h"
#include "connect_head.h"
#include "connect_color.h"

XrResult xrEndFrame(XrSession session, const XrFrameEndInfo *info) {
    REQUIRE(xrEndFrame);
    pthread_mutex_lock(&stereo_lock);
    if (xr.session == session) finish_color_locked();
    pthread_mutex_unlock(&stereo_lock);
    // Connect's stereo projection and optional cylinder are stack-local.
    // Never modify the source views, predicted time, or swapchain references.
    XrFrameEndInfo frame;
    const XrCompositionLayerBaseHeader *layers[2];
    XrCompositionLayerProjection stereo;
    XrCompositionLayerProjectionView eyes[2];
    XrCompositionLayerCylinderKHR panel;
    XrCompositionLayerSettingsFB settings;
    if (info && info->layers && info->layerCount && info->layerCount <= 2 &&
        info->layers[0] && info->layers[0]->type == XR_TYPE_COMPOSITION_LAYER_PROJECTION) {
        unsigned flags = __atomic_load_n(&enabled_features, __ATOMIC_ACQUIRE);
        frame = *info;
        memcpy(layers, info->layers, info->layerCount * sizeof(*layers));
        frame.layers = layers;
        stereo = *(const XrCompositionLayerProjection *)layers[0];
        finish_views(session, frame.displayTime, &stereo, eyes);
        layers[0] = (const void *)&stereo;
        const XrBaseInStructure *ext = stereo.next;
        if (ext && ext->type == CONNECT_SUPER_RES_FIRST &&
            ext->next && ext->next->type == CONNECT_SUPER_RES_SECOND) {
            stereo.next = ext->next->next;
            if (flags & LAYER_SETTINGS) {
                settings = (XrCompositionLayerSettingsFB){
                    .type = XR_TYPE_COMPOSITION_LAYER_SETTINGS_FB, .next = stereo.next,
                    .layerFlags = XR_COMPOSITION_LAYER_SETTINGS_QUALITY_SUPER_SAMPLING_BIT_FB
                };
                stereo.next = &settings;
            }
        }
        if (frame.layerCount == 2 && layers[1] && layers[1]->type == XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR) {
            ext = layers[1]->next;
            if (!(flags & CYLINDER)) {
                frame.layerCount = 1;
                if (!__atomic_exchange_n(&panel_warning, 1, __ATOMIC_RELAXED))
                    LOG("performance panel omitted: cylinder extension unavailable");
            } else if (!(flags & ALPHA_BLEND) && ext && ext->type == XR_TYPE_COMPOSITION_LAYER_ALPHA_BLEND_FB) {
                panel = *(const XrCompositionLayerCylinderKHR *)layers[1];
                panel.next = ext->next;
                layers[1] = (const void *)&panel;
            }
        }
        info = &frame;
    } else {
        finish_views(session, 0, NULL, eyes);
    }
    XrResult rc = real_xrEndFrame(session, info);
    if (XR_FAILED(rc) && !__atomic_exchange_n(&frame_warning, 1, __ATOMIC_RELAXED))
        LOG("first xrEndFrame failure=%d, submitted layers=%u", rc, info ? info->layerCount : 0);
    if (rc == XR_SUCCESS && info && info->layers &&
        !__atomic_load_n(&projection_logged, __ATOMIC_RELAXED)) {
        for (uint32_t i = 0; i < info->layerCount; ++i) {
            if (!info->layers[i] || info->layers[i]->type != XR_TYPE_COMPOSITION_LAYER_PROJECTION)
                continue;
            const XrCompositionLayerProjection *projection = (const void *)info->layers[i];
            if (projection->viewCount == 2 &&
                !__atomic_exchange_n(&projection_logged, 1, __ATOMIC_RELAXED))
                LOG("xrEndFrame accepted first stereo projection (video content unverified)");
        }
    }
    return rc;
}
