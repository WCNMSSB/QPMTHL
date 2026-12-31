// Host-only OpenXR test fixture. Not compiled into the device adapter.
#include "openxr/openxr.h"
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "test_stereo.h"

static TestStereo fixture;
static TestColor color;
static TestGrip grip;

TestStereo *mock_stereo(void) { return &fixture; }
TestColor *mock_color(void) { return &color; }
TestGrip *mock_grip(void) { return &grip; }

static const char *const paths[] = {
    NULL,
    "/interaction_profiles/bytedance/pico4_controller",
    "/interaction_profiles/bytedance/pico4s_controller",
    "/interaction_profiles/bytedance/pico_neo3_controller",
    "/interaction_profiles/oculus/touch_controller",
    "/user/hand/right/input/menu/click",
    "/user/hand/left/input/system/click",
    "/user/hand/left/input/battery/value",
    "/user/hand/right/input/select/click",
    "/user/hand/left/input/squeeze/click",
    "/user/hand/right/input/trigger/click",
    "/user/hand/left/input/squeeze/value",
    "/user/hand/right/input/trigger/value",
    "/user/hand/left/input/menu/click",
    "/user/hand/right/input/a/click",
    "/user/hand/left/output/haptic",
    "/user/hand/right/input/aim/pose",
    "/interaction_profiles/ext/eye_gaze_interaction",
    "/user/hand/left/input/aim/pose",
    "/user/hand/left/input/grip/pose",
    "/user/hand/right/input/grip/pose",
    "/user/hand/left",
    "/user/hand/right"
};

XrResult xrStringToPath(XrInstance instance, const char *path, XrPath *out) {
    assert(instance);
    for (size_t i = 1; i < sizeof(paths)/sizeof(paths[0]); ++i) {
        if (!strcmp(path, paths[i])) { *out = i; return XR_SUCCESS; }
    }
    return XR_ERROR_PATH_FORMAT_INVALID;
}

XrResult xrPathToString(XrInstance instance, XrPath path, uint32_t capacity, uint32_t *len, char *out) {
    assert(instance);
    if (!path || path >= sizeof(paths)/sizeof(paths[0])) return XR_ERROR_PATH_INVALID;
    *len = strlen(paths[path]) + 1;
    if (*len > capacity) return XR_ERROR_SIZE_INSUFFICIENT;
    memcpy(out, paths[path], *len);
    return XR_SUCCESS;
}

static XrResult init(const XrLoaderInitInfoBaseHeaderKHR *info) {
    assert(info->type == XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR);
    assert(info->next == (void *)9);
    return XR_ERROR_RUNTIME_UNAVAILABLE;
}
static XrResult convert_head_time(XrInstance instance,const struct timespec *t,XrTime *out) {
    assert(instance && t && out);
    fixture.conversionTime=(int64_t)t->tv_sec*1000000000LL+t->tv_nsec;
    *out=fixture.conversionTime+5000000000LL;
    return XR_SUCCESS;
}

XrResult xrGetInstanceProcAddr(XrInstance instance, const char *name, PFN_xrVoidFunction *fn) {
    if (!strcmp(name, "xrInitializeLoaderKHR")) {
        assert(!instance);
        *fn = (PFN_xrVoidFunction)init;
    } else if (!strcmp(name, "xrSuggestInteractionProfileBindings")) {
        assert(instance);
        *fn = (PFN_xrVoidFunction)xrSuggestInteractionProfileBindings;
    } else if (!strcmp(name, "xrLocateViews")) {
        assert(instance);
        *fn = (PFN_xrVoidFunction)xrLocateViews;
    } else if (!strcmp(name, "xrWaitSwapchainImage")) {
        assert(instance);
        *fn = (PFN_xrVoidFunction)xrWaitSwapchainImage;
    } else if (!strcmp(name,"xrConvertTimespecTimeToTimeKHR")) {
        assert(instance);
        *fn=(PFN_xrVoidFunction)convert_head_time;
    } else return XR_ERROR_FUNCTION_UNSUPPORTED;
    return XR_SUCCESS;
}

static const char *const names[] = {
    "XR_KHR_android_create_instance", "XR_KHR_opengl_es_enable", "XR_FB_display_refresh_rate",
    "XR_EXT_hand_tracking", "XR_FB_composition_layer_settings",
    "XR_KHR_composition_layer_cylinder", "XR_EXT_local_floor", "XR_FB_composition_layer_alpha_blend",
    "XR_KHR_convert_timespec_time"
};

static unsigned available(void) {
    return (unsigned)atoi(getenv("QPH_XR_TEST_EXTENSIONS"));
}

XrResult xrEnumerateInstanceExtensionProperties(const char *layer, uint32_t cap,
                                               uint32_t *n, XrExtensionProperties *items) {
    assert(!layer);
    *n = available();
    if (!cap) return XR_SUCCESS;
    assert(cap == *n && cap <= sizeof(names)/sizeof(*names));
    for (unsigned i = 0; i < cap; ++i) {
        assert(items[i].type == XR_TYPE_EXTENSION_PROPERTIES);
        strcpy(items[i].extensionName, names[i]);
    }
    return XR_SUCCESS;
}

XrResult xrCreateInstance(const XrInstanceCreateInfo *info, XrInstance *instance) {
    assert(info->next == (void *)1);
    if (info->enabledExtensionCount == 4) {
        assert(!strcmp(info->enabledExtensionNames[3], "XR_UNKNOWN_REQUIRED"));
        *instance = XR_NULL_HANDLE;
        return XR_ERROR_EXTENSION_NOT_PRESENT;
    }
    assert(info->enabledExtensionCount == available());
    for (unsigned i = 0; i < available(); ++i) {
        unsigned matches = 0;
        for (unsigned j = 0; j < info->enabledExtensionCount; ++j)
            if (!strcmp(info->enabledExtensionNames[j], names[i])) ++matches;
        assert(matches == 1);
    }
    *instance = (XrInstance)1;
    return XR_SUCCESS;
}

XrResult xrGetSystemProperties(XrInstance instance, XrSystemId id, XrSystemProperties *properties) {
    if (!id) return XR_ERROR_SYSTEM_INVALID;
    assert(instance && id == 2 && properties->type == XR_TYPE_SYSTEM_PROPERTIES);
    properties->systemId = id;
    if (properties->next) {
        XrSystemHandTrackingPropertiesEXT *hand = properties->next;
        assert(available() > 3 && hand->type == XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT);
        hand->supportsHandTracking = XR_TRUE;
    }
    return XR_SUCCESS;
}

XrResult xrCreateSession(XrInstance instance, const XrSessionCreateInfo *info, XrSession *session) {
    assert(instance && info->systemId == 2);
    *session = (XrSession)3;
    return XR_SUCCESS;
}

XrResult xrEnumerateSwapchainFormats(XrSession session, uint32_t capacity,
                                     uint32_t *count, int64_t *formats) {
    assert(color.active && session == (XrSession)3);
    if (color.enumerate) return color.enumerate;
    *count = color.advertise ? 2 : 1;
    if (capacity) {
        assert(capacity >= *count && formats);
        formats[0] = 0x8058;
        if (color.advertise) formats[1] = 0x8C43;
    } else assert(!formats);
    return XR_SUCCESS;
}

XrResult xrWaitSwapchainImage(XrSwapchain chain, const XrSwapchainImageWaitInfo *info) {
    assert(chain && info && info->timeout == 33 && color.active);
    return color.wait;
}

XrResult xrReleaseSwapchainImage(XrSwapchain chain, const XrSwapchainImageReleaseInfo *info) {
    assert(chain && info && info->type == XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO && color.active);
    return color.release;
}

XrResult xrDestroySwapchain(XrSwapchain chain) {
    assert(chain && color.active);
    return color.destroy;
}

XrResult xrCreateSwapchain(XrSession session, const XrSwapchainCreateInfo *info, XrSwapchain *chain) {
    if (color.active) {
        assert(session && !info->next && info->width == 1728 && info->height == 1728);
        color.creates++;
        color.format = info->format;
        if (color.create) return color.create;
        if (color.reject && info->format == 0x8C43) return XR_ERROR_SWAPCHAIN_FORMAT_UNSUPPORTED;
        *chain = (XrSwapchain)++color.last;
        return XR_SUCCESS;
    }
    assert(session && info->width == 2064 && info->height == 2208);
    const XrBaseInStructure *tail = info->next;
    assert(tail && tail->type == XR_TYPE_SWAPCHAIN_CREATE_INFO_FOVEATION_FB);
    if (info->format != 0x8058) return XR_ERROR_SWAPCHAIN_FORMAT_UNSUPPORTED;
    *chain = (XrSwapchain)4;
    return XR_SUCCESS;
}

XrResult xrCreateReferenceSpace(XrSession session, const XrReferenceSpaceCreateInfo *info, XrSpace *out) {
    assert(session && info->poseInReferenceSpace.orientation.w == 1);
    if (info->referenceSpaceType == XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT) {
        assert(available() >= 7 && info->poseInReferenceSpace.position.y == 0);
        if (getenv("QPH_XR_TEST_NO_FLOOR")) return XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
    }
    *out = (XrSpace)(uintptr_t)info->referenceSpaceType;
    if (fixture.enabled) {
        *out = (XrSpace)++fixture.handle;
        fixture.last = (XrSpace)(uintptr_t)info->referenceSpaceType;
    }
    return XR_SUCCESS;
}

XrResult xrCreateAction(XrActionSet set, const XrActionCreateInfo *info, XrAction *out) {
    assert(grip.active && set == (XrActionSet)9 && info->subactionPaths[1] == 22);
    if (!strcmp(info->actionName, "qph_touch_grip")) {
        assert(info->actionType == XR_ACTION_TYPE_POSE_INPUT && info->countSubactionPaths == 2);
        assert(!strcmp(info->localizedActionName, "Touch grip position"));
        ++grip.actions;
        if (grip.action) return grip.action;
        *out = (XrAction)43;
    } else *out = (XrAction)42;
    return XR_SUCCESS;
}
XrResult xrDestroyAction(XrAction action) {
    assert(action == (XrAction)42 || action == (XrAction)43);
    if (action == (XrAction)43) ++grip.drops;
    return XR_SUCCESS;
}
XrResult xrDestroyActionSet(XrActionSet set) {
    assert(set == (XrActionSet)9);
    return XR_SUCCESS;
}
XrResult xrCreateActionSpace(XrSession session, const XrActionSpaceCreateInfo *info, XrSpace *out) {
    assert(grip.active && session == (XrSession)3 && info && out);
    assert(info->action == (XrAction)42 || info->action == (XrAction)43);
    uintptr_t space = 50 + info->subactionPath - 21;
    if (info->action == (XrAction)43) {
        ++grip.spaces;
        if (grip.space) return grip.space;
        space += 10;
    }
    *out = (XrSpace)space;
    return XR_SUCCESS;
}
XrResult xrDestroySpace(XrSpace space) {
    if (grip.active && (space == (XrSpace)60 || space == (XrSpace)61)) ++grip.drops;
    return space ? XR_SUCCESS : XR_ERROR_HANDLE_INVALID;
}
XrResult xrDestroySession(XrSession session) { return session ? XR_SUCCESS : XR_ERROR_HANDLE_INVALID; }
XrResult xrPollEvent(XrInstance instance, XrEventDataBuffer *event) {
    assert(instance && event);
    XrEventDataSessionStateChanged data = { .type = XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED,
        .session = (XrSession)3, .state = fixture.state };
    memcpy(event, &data, sizeof(data));
    return XR_SUCCESS;
}

XrResult xrLocateSpace(XrSpace space, XrSpace base, XrTime time, XrSpaceLocation *location) {
    assert(space && base);
    if (time < 0) return XR_ERROR_TIME_INVALID;
    fixture.headQueryTime=time;
    if (fixture.history) {
        int part=space==(XrSpace)60?1:space==(XrSpace)61?2:0;
        fixture.history(part,time,location);
        return XR_SUCCESS;
    }
    if (fixture.body && (space==(XrSpace)60 || space==(XrSpace)61)) {
        *location=fixture.hand[space==(XrSpace)61];
        return XR_SUCCESS;
    }
    if (grip.active) {
        int paired = space == (XrSpace)60 || space == (XrSpace)61;
        if (paired) {
            ++grip.queries;
            assert(grip.time == time && grip.base == base);
            if (grip.locate) return grip.locate;
        } else {
            grip.time = time;
            grip.base = base;
        }
        float side = (space == (XrSpace)51 || space == (XrSpace)61) ? 1.0f : -1.0f;
        location->locationFlags = paired ? grip.flags : 15;
        location->pose = (XrPosef){ .orientation = paired ? (XrQuaternionf){0, 1, 0, 0}
                : (XrQuaternionf){0, 0, 0, 1}, .position = {side, 1, -1} };
        if (paired) {
            location->pose.position.x += grip.offset.x;
            location->pose.position.y += grip.offset.y;
            location->pose.position.z += grip.offset.z;
        }
        if (location->next) {
            XrSpaceVelocity *v = location->next;
            assert(v->type == XR_TYPE_SPACE_VELOCITY);
            v->velocityFlags = paired ? grip.velocity : 3;
            v->linearVelocity = (XrVector3f){side, paired ? 2 : 1, -1};
            v->angularVelocity = (XrVector3f){0, paired ? 4 : 3, -1};
        }
        return XR_SUCCESS;
    }
    location->locationFlags = time ? XR_SPACE_LOCATION_POSITION_VALID_BIT : 0;
    location->pose.position.y = 1.5f;
    if (fixture.enabled && time > 1) *location = fixture.head;
    return XR_SUCCESS;
}

XrResult xrLocateViews(XrSession session, const XrViewLocateInfo *info, XrViewState *state,
                       uint32_t capacity, uint32_t *count, XrView *views) {
    assert(session && info && state && fixture.enabled);
    if (info->displayTime < 0) return XR_ERROR_TIME_INVALID;
    *count = 2;
    state->viewStateFlags = fixture.flags;
    if (capacity < 2) return capacity ? XR_ERROR_SIZE_INSUFFICIENT : XR_SUCCESS;
    memcpy(views, fixture.stereo, sizeof(fixture.stereo));
    return XR_SUCCESS;
}

XrResult xrSuggestInteractionProfileBindings(XrInstance instance,
                    const XrInteractionProfileSuggestedBinding *info) {
    assert(instance && info->next == (void *)2);
    if (grip.active) {
        ++grip.bind_calls;
        assert(info->interactionProfile == 4);
        assert(info->suggestedBindings[0].binding == 18 && info->suggestedBindings[1].binding == 16);
        assert(info->suggestedBindings[0].action == (XrAction)42);
        if (info->countSuggestedBindings == 4) {
            for (unsigned i = 0; i < 2; i++) {
                assert(info->suggestedBindings[2+i].action == (XrAction)43);
                assert(info->suggestedBindings[2+i].binding == 19+i);
            }
            if (grip.reject_binding) return XR_ERROR_PATH_UNSUPPORTED;
            ++grip.binds;
        } else assert(info->countSuggestedBindings == 2);
        return XR_SUCCESS;
    }
    if (info->interactionProfile == 17) {
        assert(info->countSuggestedBindings == 10);
        return XR_ERROR_PATH_UNSUPPORTED;
    }
    assert(info->interactionProfile == 4 && info->countSuggestedBindings == 6);
    for (unsigned i = 0; i < 6; ++i) {
        assert(info->suggestedBindings[i].binding == 11 + i);
        assert(info->suggestedBindings[i].action == (XrAction)(uintptr_t)(5 + i));
    }
    return XR_SUCCESS;
}

XrResult xrEndFrame(XrSession session, const XrFrameEndInfo *info) {
    assert(session);
    if (fixture.enabled) {
        fixture.time = info->displayTime;
        fixture.layers = info->layerCount;
        if (info->layerCount) {
            const XrCompositionLayerProjection *layer = (const void *)info->layers[0];
            assert(layer->viewCount == 2);
            fixture.space = layer->space;
            memcpy(fixture.output, layer->views, sizeof(fixture.output));
            const XrBaseInStructure *next = layer->next;
            fixture.settings = next && next->type == XR_TYPE_COMPOSITION_LAYER_SETTINGS_FB;
        }
        return fixture.result;
    }
    if (!info->layerCount) return XR_ERROR_SESSION_LOST;
    if (info->displayTime == 0) return XR_SUCCESS;
    assert(info->layerCount == (available() >= 7 ? 2u : 1u));
    const XrCompositionLayerProjection *stereo = (const void *)info->layers[0];
    assert(stereo->viewCount == 2 && stereo->views[1].subImage.swapchain == (XrSwapchain)4);
    const XrBaseInStructure *tail = stereo->next;
    if (available() >= 7) {
        const XrCompositionLayerSettingsFB *settings = (const void *)tail;
        assert(settings->type == XR_TYPE_COMPOSITION_LAYER_SETTINGS_FB);
        assert(settings->layerFlags == XR_COMPOSITION_LAYER_SETTINGS_QUALITY_SUPER_SAMPLING_BIT_FB);
        tail = settings->next;
        assert(info->layers[1]->type == XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR);
        const XrBaseInStructure *alpha = info->layers[1]->next;
        if (available() == 8) assert(alpha && alpha->type == XR_TYPE_COMPOSITION_LAYER_ALPHA_BLEND_FB);
        else assert(!alpha);
    }
    assert(tail && tail->type == XR_TYPE_COMPOSITION_LAYER_IMAGE_LAYOUT_FB);
    return info->displayTime < 0 ? XR_ERROR_TIME_INVALID : XR_SUCCESS;
}
