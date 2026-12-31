// Host and Android ARM64 test driver. The fixture supplies only synthetic poses.
#include <dlfcn.h>
#include <math.h>
#include "test_stereo.h"

static void close_to(float a, float b) {
    assert(fabsf(a - b) < 0.00001f);
}

static XrSpace reference(XrSession session, XrReferenceSpaceType type, float y) {
    XrReferenceSpaceCreateInfo ref = { .type = XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType = type, .poseInReferenceSpace = { .orientation.w = 1, .position.y = y } };
    XrSpace space;
    assert(xrCreateReferenceSpace(session, &ref, &space) == XR_SUCCESS);
    assert(ref.referenceSpaceType == type && ref.poseInReferenceSpace.position.y == y);
    return space;
}

static void sample(XrSpace view, XrSpace floor, XrTime time) {
    XrSpaceLocation loc = { .type = XR_TYPE_SPACE_LOCATION };
    assert(xrLocateSpace(view, floor, time, &loc) == XR_SUCCESS);
}

static void test_projection(void) {
    void *library = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    assert(library);
    TestStereo *(*get)(void) = (TestStereo *(*)(void))dlsym(library, "mock_stereo");
    assert(get);
    TestStereo *mock = get();
    *mock = (TestStereo){ .enabled = XR_TRUE, .handle = 10, .flags = 15,
        .head = { .type = XR_TYPE_SPACE_LOCATION, .locationFlags = 15 } };
    for (int i = 0; i < 2; i++) {
        float side = i ? 1 : -1;
        mock->stereo[i] = (XrView){
            .type = XR_TYPE_VIEW,
            .pose = { {0, side*0.25881905f, 0, 0.96592583f}, {side*0.031f, 0.01f, -0.02f} },
            .fov = { -0.9f + side*0.1f, 0.9f + side*0.1f, 0.88f, -0.92f + side*0.01f }
        };
    }
    assert(setenv("QPH_XR_TEST_EXTENSIONS", "7", 1) == 0);
    const char *ext[] = { "XR_KHR_android_create_instance", "XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate", "XR_EXT_hand_tracking", "XR_FB_composition_layer_settings" };
    XrInstanceCreateInfo create = { .type = XR_TYPE_INSTANCE_CREATE_INFO, .next = (void *)1,
        .enabledExtensionCount = 5, .enabledExtensionNames = ext };
    XrInstance instance;
    assert(xrCreateInstance(&create, &instance) == XR_SUCCESS);
    XrSessionCreateInfo ci = { .type = XR_TYPE_SESSION_CREATE_INFO, .systemId = 2 };
    XrSession session;
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    XrSpace view = reference(session, XR_REFERENCE_SPACE_TYPE_VIEW, 0);
    XrSpace other = reference(session, XR_REFERENCE_SPACE_TYPE_LOCAL, 0);
    XrSpace stage = reference(session, XR_REFERENCE_SPACE_TYPE_STAGE, 0);
    XrSpace local = reference(session, XR_REFERENCE_SPACE_TYPE_LOCAL, 0);
    sample(local, stage, 1);
    XrSpace floor = reference(session, XR_REFERENCE_SPACE_TYPE_LOCAL, -1.5f);
    assert((uintptr_t)mock->last == XR_REFERENCE_SPACE_TYPE_LOCAL);
    assert(local != floor && other != local);

    XrTime t = 3000000000LL;
    XrViewLocateInfo info = { .type = XR_TYPE_VIEW_LOCATE_INFO,
        .viewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO,
        .displayTime = t, .space = view };
    XrViewState state = { .type = XR_TYPE_VIEW_STATE };
    XrView from_xr[2] = { { .type = XR_TYPE_VIEW }, { .type = XR_TYPE_VIEW } };
    uint32_t count = 0;
    PFN_xrVoidFunction fn;
    assert(xrGetInstanceProcAddr(instance, "xrLocateViews", &fn) == XR_SUCCESS);
    PFN_xrLocateViews locate = (PFN_xrLocateViews)fn;
    XrPosef video = { {0.5f, 0, 0, 0.8660254f}, {0.3f, 1.6f, -0.5f} };
    mock->head.pose = video;
    // A more recent pose cannot be substituted for the one attached to the image.
    mock->head.pose.orientation = (XrQuaternionf){0.57357644f, 0, 0, 0.81915204f};
    mock->head.pose.position.z += 0.02f;
    sample(view, floor, t - 30000000);

    XrBaseInStructure second = { (XrStructureType)1000300001, NULL };
    XrBaseInStructure first = { (XrStructureType)1000397000, &second };
    XrCompositionLayerProjectionView views[2] = {0}, original[2];
    for (int i = 0; i < 2; i++) {
        views[i].type = XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW;
        views[i].next = (void *)(uintptr_t)(20+i);
        views[i].pose = video;
        views[i].fov = mock->stereo[i].fov;
        views[i].fov.angleUp = -mock->stereo[0].fov.angleDown;
        views[i].fov.angleDown = mock->stereo[0].fov.angleDown;
        views[i].subImage = (XrSwapchainSubImage){ .swapchain = (XrSwapchain)(uintptr_t)(4+i),
            .imageRect.extent = {1728, 1728}, .imageArrayIndex = (uint32_t)i };
    }
    memcpy(original, views, sizeof(views));
    XrCompositionLayerProjection layer = { .type = XR_TYPE_COMPOSITION_LAYER_PROJECTION,
        .next = &first, .space = local, .viewCount = 2, .views = views };
    XrCompositionLayerCylinderKHR panel = { .type = XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR };
    const XrCompositionLayerBaseHeader *layers[] = { (const void *)&layer, (const void *)&panel };
    XrFrameEndInfo frame = { .type = XR_TYPE_FRAME_END_INFO, .layers = layers,
        .layerCount = 2, .displayTime = t };
#define LOCATE() assert(locate(session, &info, &state, 2, &count, from_xr) == XR_SUCCESS && count == 2)
#define SUBMIT() assert(xrEndFrame(session, &frame) == mock->result && mock->time == frame.displayTime)
#define UNCHANGED() do { SUBMIT(); assert(mock->space == layer.space && !memcmp(mock->output, views, sizeof(views))); } while (0)
    LOCATE();
    for (int i=0; i<2; ++i) {
        XrView expected = mock->stereo[i];
        expected.fov = views[i].fov;
        assert(!memcmp(from_xr+i, &expected, sizeof(expected)));
        close_to(from_xr[i].fov.angleUp, 0.93f);
        close_to(from_xr[i].fov.angleDown, -0.93f);
        close_to(mock->stereo[i].fov.angleUp, 0.88f);
    }
    SUBMIT();
    assert(mock->layers == 2 && mock->settings && mock->space == floor);
    assert(layer.space == local && layer.views == views && layer.next == &first);
    assert(!memcmp(original, views, sizeof(views)));
    for (int i = 0; i < 2; ++i) {
        const XrCompositionLayerProjectionView *out = mock->output + i;
        assert(out->next == views[i].next && !memcmp(&out->fov, &views[i].fov, sizeof(out->fov)));
        assert(!memcmp(&out->subImage, &views[i].subImage, sizeof(out->subImage)));
        float side = i ? 1 : -1;
        close_to(out->pose.position.x, 0.3f + side*0.031f);
        close_to(out->pose.position.y, 1.6223205f);
        close_to(out->pose.position.z, -0.50133975f);
        close_to(out->pose.orientation.x, 0.48296291f);
        close_to(out->pose.orientation.y, side*0.22414387f);
        close_to(out->pose.orientation.z, side*0.12940952f);
        close_to(out->pose.orientation.w, 0.83651630f);
    }
    UNCHANGED();  // Never reuse a consumed sample.
    info.space = other; LOCATE();
    assert(!memcmp(from_xr,mock->stereo,sizeof(from_xr)));
    info.space = view;
    XrFovf old = mock->stereo[1].fov;
    mock->stereo[1].fov.angleUp = 1.02f;
    LOCATE();
    for (int i=0; i<2; ++i) {
        close_to(from_xr[i].fov.angleUp, 1.02f);
        close_to(from_xr[i].fov.angleDown, -1.02f);
    }
    UNCHANGED();  // stale layer still carries the older frustum
    const float malformed[] = {NAN, 1.6f, 0, -0.2f};
    for (unsigned k=0; k<sizeof(malformed)/sizeof(malformed[0]); ++k) {
        mock->stereo[1].fov.angleUp = malformed[k];
        LOCATE();
        assert(!memcmp(from_xr,mock->stereo,sizeof(from_xr)));
        UNCHANGED();
    }
    mock->stereo[1].fov = old;
    layer.next = NULL;
    frame.layerCount = 1;
    LOCATE(); frame.displayTime++; UNCHANGED(); frame.displayTime = t;
    LOCATE(); views[0].pose.position.x -= 0.03f; UNCHANGED(); views[0] = original[0];
    LOCATE(); views[0].pose.orientation.w = NAN; UNCHANGED(); views[0] = original[0];
    LOCATE(); views[1].fov.angleUp -= 0.1f; UNCHANGED(); views[1] = original[1];
    LOCATE(); layer.space = other; UNCHANGED(); layer.space = local;
    LOCATE(); layer.space = floor; UNCHANGED(); layer.space = local;
    LOCATE(); mock->flags = 1; LOCATE(); UNCHANGED(); mock->flags = 15;
    LOCATE(); info.space = stage; LOCATE(); UNCHANGED(); info.space = view;
    LOCATE(); assert(locate(session, &info, &state, 0, &count, NULL) == XR_SUCCESS); UNCHANGED();
    LOCATE(); assert(locate(session, &info, &state, 1, &count, from_xr) == XR_ERROR_SIZE_INSUFFICIENT); UNCHANGED();
    LOCATE(); info.displayTime = -1;
    assert(locate(session, &info, &state, 2, &count, from_xr) == XR_ERROR_TIME_INVALID);
    UNCHANGED(); info.displayTime = t;
    LOCATE(); session = (XrSession)9; UNCHANGED(); session = (XrSession)3;
    LOCATE(); views[0].pose.position.y = views[1].pose.position.y = 0.1f;
    UNCHANGED(); memcpy(views, original, sizeof(views));
    mock->result = XR_ERROR_SESSION_LOST;
    LOCATE(); SUBMIT(); mock->result = XR_SUCCESS;
    mock->head.locationFlags = XR_SPACE_LOCATION_POSITION_VALID_BIT;
    sample(view, floor, t); LOCATE(); UNCHANGED();
    mock->head.locationFlags = 15;
    sample(view, floor, t - 300000000); LOCATE(); UNCHANGED();
    // Recenter reuses the projection space while replacing the floor.
    assert(xrDestroySpace(other) == XR_SUCCESS);
    other = reference(session, XR_REFERENCE_SPACE_TYPE_LOCAL, 0);
    sample(other, stage, 0);
    floor = reference(session, XR_REFERENCE_SPACE_TYPE_LOCAL, 0);
    assert((uintptr_t)mock->last == XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT);
    LOCATE(); UNCHANGED();
    video.orientation = (XrQuaternionf){0, -0.70710678f, 0, 0.70710678f};
    views[0].pose = views[1].pose = mock->head.pose = video;
    sample(view, floor, t); LOCATE(); SUBMIT();
    assert(mock->space == floor && !mock->settings);
    close_to(mock->output[0].pose.position.x, 0.32f);
    close_to(mock->output[0].pose.position.z, -0.531f);
    close_to(mock->output[1].pose.position.z, -0.469f);
    XrEventDataBuffer event = { .type = XR_TYPE_EVENT_DATA_BUFFER };
    mock->state = XR_SESSION_STATE_VISIBLE;
    assert(xrPollEvent(instance, &event) == XR_SUCCESS);
    sample(view, floor, t); LOCATE(); UNCHANGED();
    assert(!memcmp(&from_xr[0].fov,&views[0].fov,sizeof(XrFovf)));
    mock->state = XR_SESSION_STATE_FOCUSED;
    assert(xrPollEvent(instance, &event) == XR_SUCCESS);
    LOCATE(); UNCHANGED();
    sample(view, floor, t); LOCATE(); SUBMIT(); assert(mock->space == floor);
    for (int i=0; i<370; ++i) {
        t += 13888889;
        info.displayTime = frame.displayTime = t;
        sample(view, floor, t - 30000000);
        LOCATE(); SUBMIT(); assert(mock->space == floor);
    }
    LOCATE(); assert(xrDestroySpace(floor) == XR_SUCCESS); UNCHANGED();
    assert(xrDestroySession(session) == XR_SUCCESS);
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    sample(view, floor, t); LOCATE(); UNCHANGED();
    mock->enabled = XR_FALSE;
    dlclose(library);
    puts("PASS stereo pitch, yaw, space, recenter, focus, stale or invalid input and caller data");
    puts("PASS vertical FOV for first frame, full coverage, horizontal overlap, invalid FOV and telemetry");
#undef LOCATE
#undef SUBMIT
#undef UNCHANGED
}
