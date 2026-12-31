// Exercise the same dlopen, symbol forwarding and conversion code on the host.
#define _POSIX_C_SOURCE 200809L
#include "openxr/openxr.h"
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "test_projection.h"
#include "test_color.h"
#include "test_grip.h"

static void test_render(const char *level) {
    assert(setenv("QPH_XR_TEST_EXTENSIONS", level, 1) == 0);
    const char *extensions[] = { "XR_KHR_android_create_instance", "XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate", "XR_EXT_eye_gaze_interaction", "XR_EXT_hand_tracking",
        "XR_FB_composition_layer_settings", "XR_FB_composition_layer_alpha_blend",
        "XR_KHR_composition_layer_cylinder" };
    XrInstanceCreateInfo input = { .type = XR_TYPE_INSTANCE_CREATE_INFO, .next = (void *)1,
        .enabledExtensionCount = atoi(level) == 8 ? 8 : 7, .enabledExtensionNames = extensions };
    XrInstance instance;
    assert(xrCreateInstance(&input, &instance) == XR_SUCCESS);
    XrSystemEyeGazeInteractionPropertiesEXT eye = {
        .type = XR_TYPE_SYSTEM_EYE_GAZE_INTERACTION_PROPERTIES_EXT, .supportsEyeGazeInteraction = XR_TRUE };
    XrSystemProperties properties = { .type = XR_TYPE_SYSTEM_PROPERTIES, .next = &eye };
    assert(xrGetSystemProperties(instance, 0, &properties) == XR_ERROR_SYSTEM_INVALID);
    assert(properties.next == &eye && eye.supportsEyeGazeInteraction);
    assert(xrGetSystemProperties(instance, 2, &properties) == XR_SUCCESS);
    assert(properties.systemId == 2 && properties.next == &eye && !eye.supportsEyeGazeInteraction);
    XrSystemHandTrackingPropertiesEXT hand = { .type = XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT };
    properties.next = &hand;
    assert(xrGetSystemProperties(instance, 2, &properties) == XR_SUCCESS);
    assert(properties.next == &hand && hand.supportsHandTracking == (atoi(level) > 3));
    XrSessionCreateInfo ci = { .type = XR_TYPE_SESSION_CREATE_INFO, .systemId = properties.systemId };
    XrSession session;
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);

    XrReferenceSpaceCreateInfo ref = { .type = XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL, .poseInReferenceSpace.orientation.w = 1 };
    XrSpace local, stage, floor;
    assert(xrCreateReferenceSpace(session, &ref, &local) == XR_SUCCESS);
    ref.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_STAGE;
    assert(xrCreateReferenceSpace(session, &ref, &stage) == XR_SUCCESS);
    XrSpaceLocation loc = { .type = XR_TYPE_SPACE_LOCATION };
    ref.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL;
    ref.poseInReferenceSpace.position.y = -1.5f;
    assert(xrLocateSpace(local, stage, 1, &loc) == XR_SUCCESS);
    assert(xrCreateReferenceSpace(session, &ref, &floor) == XR_SUCCESS && floor == local);
    assert(xrLocateSpace(local, stage, 0, &loc) == XR_SUCCESS && !loc.locationFlags);
    assert(xrCreateReferenceSpace(session, &ref, &floor) == XR_SUCCESS);
    assert((uintptr_t)floor == (atoi(level) > 3 ? XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT
                                               : XR_REFERENCE_SPACE_TYPE_LOCAL));
    assert(ref.poseInReferenceSpace.position.y == -1.5f);
    // Recenter recreates LOCAL before re-querying floor height.
    assert(xrCreateReferenceSpace(session, &ref, &local) == XR_SUCCESS);
    assert(xrLocateSpace(local, stage, -1, &loc) == XR_ERROR_TIME_INVALID);
    assert(setenv("QPH_XR_TEST_NO_FLOOR", "1", 1) == 0);
    assert(xrCreateReferenceSpace(session, &ref, &floor) == XR_SUCCESS && floor == local);
    assert(unsetenv("QPH_XR_TEST_NO_FLOOR") == 0);

    XrBaseInStructure tail = { XR_TYPE_SWAPCHAIN_CREATE_INFO_FOVEATION_FB, NULL };
    XrBaseInStructure private_hint = { (XrStructureType)1200006083, &tail };
    XrSwapchainCreateInfo sc = { .type = XR_TYPE_SWAPCHAIN_CREATE_INFO, .next = &private_hint,
        .width = 2064, .height = 2208 };
    XrSwapchain chain;
    assert(xrCreateSwapchain(session, &sc, &chain) == XR_ERROR_SWAPCHAIN_FORMAT_UNSUPPORTED);
    sc.format = 0x8058;
    assert(xrCreateSwapchain(session, &sc, &chain) == XR_SUCCESS);
    assert(sc.next == &private_hint && private_hint.next == &tail);
    sc.next = &tail;
    assert(xrCreateSwapchain(session, &sc, &chain) == XR_SUCCESS);

    XrBaseInStructure layout = { XR_TYPE_COMPOSITION_LAYER_IMAGE_LAYOUT_FB, NULL };
    XrBaseInStructure second = { (XrStructureType)1000300001, &layout };
    XrBaseInStructure first = { (XrStructureType)1000397000, &second };
    XrCompositionLayerProjectionView views[2] = { 0 };
    views[1].subImage.swapchain = chain;
    XrCompositionLayerProjection stereo = { .type = XR_TYPE_COMPOSITION_LAYER_PROJECTION,
        .next = &first, .viewCount = 2, .views = views };
    XrCompositionLayerAlphaBlendFB alpha = { .type = XR_TYPE_COMPOSITION_LAYER_ALPHA_BLEND_FB };
    XrCompositionLayerCylinderKHR panel = { .type = XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR, .next = &alpha };
    const XrCompositionLayerBaseHeader *layers[] = { (const void *)&stereo, (const void *)&panel };
    XrFrameEndInfo frame = { .type = XR_TYPE_FRAME_END_INFO, .layers = layers, .layerCount = 2, .displayTime = -1 };
    assert(xrEndFrame(session, &frame) == XR_ERROR_TIME_INVALID);
    frame.displayTime = 42;
    assert(xrEndFrame(session, &frame) == XR_SUCCESS);
    assert(frame.layerCount == 2 && frame.layers == layers && stereo.next == &first && panel.next == &alpha);
}

int main(void) {
    assert(setenv("QPH_XR_TEST_EXTENSIONS", "3", 1) == 0);
    XrInstance instance = (XrInstance)1;
    PFN_xrVoidFunction fn;
    assert(xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR", &fn) == XR_SUCCESS);
    const XrLoaderInitInfoBaseHeaderKHR init = { XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR, (void *)9 };
    assert(((PFN_xrInitializeLoaderKHR)fn)(&init) == XR_ERROR_RUNTIME_UNAVAILABLE);
    assert(xrGetInstanceProcAddr(instance, "xrGetBodyTrackerPosePICO", &fn)
           == XR_SUCCESS && fn);
    assert(xrGetInstanceProcAddr(instance, NULL, &fn) == XR_ERROR_VALIDATION_FAILURE);
    assert(xrDestroyInstance(instance) == XR_ERROR_INITIALIZATION_FAILED);

    const char *extensions[] = { "XR_KHR_android_create_instance", "XR_KHR_opengl_es_enable",
        "XR_PICO_body_tracking", "XR_FB_display_refresh_rate", "XR_BD_motion_tracking",
        "XR_EXT_eye_gaze_interaction", "XR_UNKNOWN_REQUIRED" };
    XrInstanceCreateInfo input = { .type = XR_TYPE_INSTANCE_CREATE_INFO, .next = (void *)1,
        .enabledExtensionCount = 7, .enabledExtensionNames = extensions };
    XrInstance other;
    assert(xrCreateInstance(&input, &other) == XR_ERROR_EXTENSION_NOT_PRESENT);
    assert(input.enabledExtensionCount == 7 && !strcmp(extensions[2], "XR_PICO_body_tracking"));

    XrActionSuggestedBinding bindings[10];
    for (unsigned i = 0; i < 10; ++i) {
        bindings[i].binding = i < 6 ? 5 + i : 7 + i;
        bindings[i].action = (XrAction)(uintptr_t)(1 + i);
    }
    XrInteractionProfileSuggestedBinding info = {
        .type = XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING, .next = (void *)2,
        .countSuggestedBindings = 10, .suggestedBindings = bindings };
    assert(xrGetInstanceProcAddr(instance, "xrSuggestInteractionProfileBindings", &fn) == XR_SUCCESS);
    for (unsigned p = 1; p <= 3; ++p) {
        info.interactionProfile = p;
        assert(((PFN_xrSuggestInteractionProfileBindings)fn)(instance, &info) == XR_SUCCESS);
        assert(info.interactionProfile == p && info.countSuggestedBindings == 10);
        assert(bindings[4].binding == 9 && bindings[5].binding == 10);
    }
    info.interactionProfile = 17;
    assert(xrSuggestInteractionProfileBindings(instance, &info) == XR_ERROR_PATH_UNSUPPORTED);
    info.interactionProfile = 2;
    info.countSuggestedBindings = 4;
    assert(xrSuggestInteractionProfileBindings(instance, &info) == XR_ERROR_PATH_UNSUPPORTED);
    bindings[0].binding = 0;
    assert(xrSuggestInteractionProfileBindings(instance, &info) == XR_ERROR_PATH_INVALID);
    XrPath hand;
    assert(xrStringToPath(instance, "/user/hand/left/input/menu/click", &hand) == XR_SUCCESS && hand == 13);
    XrCompositionLayerProjection projection = { .type = XR_TYPE_COMPOSITION_LAYER_PROJECTION, .viewCount = 2 };
    const XrCompositionLayerBaseHeader *layers[] = { (const void *)&projection };
    XrFrameEndInfo frame = { .type = XR_TYPE_FRAME_END_INFO, .layers = layers };
    assert(xrEndFrame((XrSession)1, &frame) == XR_ERROR_SESSION_LOST);
    frame.layerCount = 1;
    assert(xrEndFrame((XrSession)1, &frame) == XR_SUCCESS);
    test_render("7");
    test_render("8");
    test_render("3");
    test_projection();
    test_color();
    test_grip();
    puts("OpenXR host adapter tests passed");
    return 0;
}
