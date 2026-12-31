// Part of quest_xr.c. This matches the reference-space and RenderLayer calls
// in the verified 10.6.6 library. No additional reads from the headset.
#include <math.h>

typedef struct {
    XrTime time;
    XrPosef pose;
} HeadSample;

typedef struct {
    unsigned frames, restored, same, earlier, later, unknown;
} ProjectionCounts;

typedef struct {
    XrInstance instance;
    XrSession session;
    XrSpace view, local, stage, projection, floor;
    uint64_t epoch;
    bool inactive;
    XrSessionState state;
    XrTime time;
    XrPosef eye[2];
    XrFovf fov[2];
    HeadSample head[32];
    unsigned next, reported;
    bool logged_fov;
    ProjectionCounts counts;
} StereoState;

static pthread_mutex_t stereo_lock = PTHREAD_MUTEX_INITIALIZER;
// Historical head queries must finish before their OpenXR handles are destroyed.
static pthread_mutex_t head_query_lock = PTHREAD_MUTEX_INITIALIZER;
static StereoState xr;
static _Thread_local struct {
    uint64_t epoch;
    XrSpace local;
    float height;
    bool invalid;
} query;

// Connect runs a single live XR session, but locating poses, creating
// reference spaces and rendering can occur on different threads. Never
// hold stereo_lock across a call to the underlying loader.
static void clear_samples(void) {
    ++xr.epoch;
    xr.time = 0;
    xr.next = 0;
    memset(xr.eye, 0, sizeof(xr.eye));
    memset(xr.head, 0, sizeof(xr.head));
}

static bool usable_pose(XrPosef p) {
    XrQuaternionf q = p.orientation;
    float n = q.x*q.x + q.y*q.y + q.z*q.z + q.w*q.w;
    return n > 0.999f && n < 1.001f && isfinite(p.position.x) &&
           isfinite(p.position.y) && isfinite(p.position.z);
}

static bool vertical_only(XrPosef p) {
    XrQuaternionf q = p.orientation;
    return q.w == 1 && q.x == 0 && q.y == 0 && q.z == 0 &&
           p.position.x == 0 && p.position.z == 0 && isfinite(p.position.y);
}

static XrQuaternionf multiply(XrQuaternionf a, XrQuaternionf b) {
    return (XrQuaternionf){
        a.w*b.x + a.x*b.w + a.y*b.z - a.z*b.y,
        a.w*b.y - a.x*b.z + a.y*b.w + a.z*b.x,
        a.w*b.z + a.x*b.y - a.y*b.x + a.z*b.w,
        a.w*b.w - a.x*b.x - a.y*b.y - a.z*b.z
    };
}

// The image was rendered for the *video* pose, not the latest head sample.
// Compose the VIEW-relative eye transform on the right in OpenXR coordinates.
static XrPosef eye_pose(XrPosef video, XrPosef eye) {
    XrQuaternionf q = video.orientation;
    XrQuaternionf v = { eye.position.x, eye.position.y, eye.position.z, 0 };
    XrQuaternionf inv = { -q.x, -q.y, -q.z, q.w };
    XrQuaternionf offset = multiply(multiply(q, v), inv);
    return (XrPosef){ multiply(q, eye.orientation),
        {video.position.x + offset.x, video.position.y + offset.y, video.position.z + offset.z} };
}

XrResult xrCreateSession(XrInstance instance, const XrSessionCreateInfo *info, XrSession *session) {
    REQUIRE(xrCreateSession);
    XrResult rc = real_xrCreateSession(instance, info, session);
    if (rc == XR_SUCCESS) {
        __atomic_store_n(&projection_logged, 0, __ATOMIC_RELAXED);
        __atomic_store_n(&panel_warning, 0, __ATOMIC_RELAXED);
        __atomic_store_n(&frame_warning, 0, __ATOMIC_RELAXED);
        pthread_mutex_lock(&stereo_lock);
        reset_color_locked();
        xr = (StereoState){ .instance = instance, .session = *session, .epoch = xr.epoch + 1 };
        pthread_mutex_unlock(&stereo_lock);
    }
    LOG("xrCreateSession=%d", rc);
    return rc;
}

XrResult xrDestroySession(XrSession session) {
    REQUIRE(xrDestroySession);
    pthread_mutex_lock(&head_query_lock);
    XrResult rc = real_xrDestroySession(session);
    if (rc == XR_SUCCESS) {
        forget_grip_session(session);
        pthread_mutex_lock(&stereo_lock);
        if (session == xr.session) {
            reset_color_locked();
            xr = (StereoState){ .epoch = xr.epoch + 1 };
        }
        pthread_mutex_unlock(&stereo_lock);
    }
    pthread_mutex_unlock(&head_query_lock);
    return rc;
}

XrResult xrDestroyInstance(XrInstance instance) {
    REQUIRE(xrDestroyInstance);
    pthread_mutex_lock(&head_query_lock);
    XrResult rc = real_xrDestroyInstance(instance);
    if (rc == XR_SUCCESS) {
        body_forget(instance);
        forget_grip_actions();
        pthread_mutex_lock(&stereo_lock);
        if (instance == xr.instance) {
            reset_color_locked();
            xr = (StereoState){ .epoch = xr.epoch + 1 };
        }
        pthread_mutex_unlock(&stereo_lock);
    }
    pthread_mutex_unlock(&head_query_lock);
    return rc;
}

XrResult xrPollEvent(XrInstance instance, XrEventDataBuffer *event) {
    REQUIRE(xrPollEvent);
    XrResult rc = real_xrPollEvent(instance, event);
    if (rc != XR_SUCCESS || !event) return rc;
    pthread_mutex_lock(&stereo_lock);
    if (instance == xr.instance && event->type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
        const XrEventDataSessionStateChanged *state = (const void *)event;
        if (state->session == xr.session) {
            xr.state = state->state;
            xr.inactive = state->state != XR_SESSION_STATE_FOCUSED;
            clear_samples();
        }
    } else if (instance == xr.instance && event->type == XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
        const XrEventDataReferenceSpaceChangePending *change = (const void *)event;
        if (change->session == xr.session) clear_samples();
    }
    pthread_mutex_unlock(&stereo_lock);
    return rc;
}

XrResult xrDestroySpace(XrSpace space) {
    REQUIRE(xrDestroySpace);
    pthread_mutex_lock(&head_query_lock);
    XrResult rc = real_xrDestroySpace(space);
    if (rc == XR_SUCCESS && space) {
        destroy_grip_space(space);
        pthread_mutex_lock(&stereo_lock);
        if (space == xr.view || space == xr.local || space == xr.stage ||
                space == xr.projection || space == xr.floor) {
            if (space == xr.view) xr.view = XR_NULL_HANDLE;
            if (space == xr.local) xr.local = XR_NULL_HANDLE;
            if (space == xr.stage) xr.stage = XR_NULL_HANDLE;
            if (space == xr.projection) xr.projection = XR_NULL_HANDLE;
            if (space == xr.floor) xr.floor = XR_NULL_HANDLE;
            clear_samples();
        }
        pthread_mutex_unlock(&stereo_lock);
    }
    pthread_mutex_unlock(&head_query_lock);
    return rc;
}

XrResult xrLocateSpace(XrSpace space, XrSpace base, XrTime time, XrSpaceLocation *location) {
    REQUIRE(xrLocateSpace);
    pthread_mutex_lock(&stereo_lock);
    uint64_t epoch = xr.epoch;
    pthread_mutex_unlock(&stereo_lock);
    XrResult rc = real_xrLocateSpace(space, base, time, location);
    query.local = XR_NULL_HANDLE;
    if (!space || !base) return rc;
    if (rc == XR_SUCCESS && time > 0 && location)
        locate_grip(space, base, time, location);
    pthread_mutex_lock(&stereo_lock);
    if (epoch == xr.epoch && space == xr.local && base == xr.stage) {
        query.local = space;
        query.epoch = epoch;
        query.invalid = rc != XR_SUCCESS || !location ||
            !(location->locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT) ||
            !isfinite(location->pose.position.y);
        query.height = query.invalid ? 0 : location->pose.position.y;
    } else if (epoch == xr.epoch && space == xr.view && base == xr.floor && !xr.inactive) {
        XrSpaceLocationFlags valid = XR_SPACE_LOCATION_POSITION_VALID_BIT |
            XR_SPACE_LOCATION_ORIENTATION_VALID_BIT | XR_SPACE_LOCATION_POSITION_TRACKED_BIT |
            XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;
        if (rc == XR_SUCCESS && time > 0 && location && (location->locationFlags & valid) == valid &&
                usable_pose(location->pose)) {
            xr.head[xr.next++ % (sizeof(xr.head) / sizeof(xr.head[0]))] = (HeadSample){time, location->pose};
        } else {
            clear_samples();
        }
    }
    pthread_mutex_unlock(&stereo_lock);
    return rc;
}

// CreateFloorSpace uses the negative LOCAL-in-STAGE height immediately
// after locating it. ResetSpaces uses a new LOCAL for that query but keeps
// the original projection LOCAL. Do not confuse the two handles.
XrResult xrCreateReferenceSpace(XrSession session, const XrReferenceSpaceCreateInfo *info,
                                XrSpace *space) {
    REQUIRE(xrCreateReferenceSpace);
    if (!info || !space) return XR_ERROR_VALIDATION_FAILURE;
    XrReferenceSpaceType type = info->referenceSpaceType;
    XrPosef pose = info->poseInReferenceSpace;
    bool ordinary = !info->next && vertical_only(pose);
    pthread_mutex_lock(&stereo_lock);
    uint64_t epoch = xr.epoch;
    bool floor_pair = ordinary && type == XR_REFERENCE_SPACE_TYPE_LOCAL &&
        session == xr.session && query.local && query.epoch == epoch && query.local == xr.local &&
        (query.invalid || pose.position.y == -query.height);
    pthread_mutex_unlock(&stereo_lock);
    XrSpace local = query.local;
    query.local = XR_NULL_HANDLE;
    XrResult rc = XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
    if (floor_pair && query.invalid && (__atomic_load_n(&enabled_features, __ATOMIC_ACQUIRE) & LOCAL_FLOOR)) {
        XrReferenceSpaceCreateInfo copy = *info;
        copy.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT;
        copy.poseInReferenceSpace.position.y = 0;
        rc = real_xrCreateReferenceSpace(session, &copy, space);
        LOG("LOCAL-in-STAGE position unavailable, LOCAL_FLOOR_EXT=%d", rc);
    }
    if (rc == XR_ERROR_REFERENCE_SPACE_UNSUPPORTED)
        rc = real_xrCreateReferenceSpace(session, info, space);
    if (rc != XR_SUCCESS || !ordinary) return rc;
    pthread_mutex_lock(&stereo_lock);
    if (epoch == xr.epoch && session == xr.session && session) {
        if (floor_pair) {
            if (!xr.projection) xr.projection = local;
            xr.floor = *space;
            clear_samples();
        } else if (pose.position.y == 0) {
            if (type == XR_REFERENCE_SPACE_TYPE_VIEW) xr.view = *space;
            if (type == XR_REFERENCE_SPACE_TYPE_STAGE) xr.stage = *space;
            if (type == XR_REFERENCE_SPACE_TYPE_LOCAL) xr.local = *space;
            clear_samples();
        }
    }
    pthread_mutex_unlock(&stereo_lock);
    return rc;
}

static bool usable_fov(XrFovf fov) {
    return isfinite(fov.angleLeft) && isfinite(fov.angleRight) &&
           isfinite(fov.angleUp) && isfinite(fov.angleDown) &&
           fov.angleLeft < fov.angleRight && fov.angleDown < fov.angleUp;
}

// The 10.6.6 client sends a new FOV only when the horizontal span
// changes. Use the same enclosing vertical frustum for the video request
// and the submitted texture, starting with the first VIEW query (even
// before FOCUSED). Leave the asymmetric horizontal overlap intact.
static bool video_frustum(XrView views[2]) {
    float half = 0;
    for (int i = 0; i < 2; ++i) {
        XrFovf f = views[i].fov;
        if (!usable_fov(f) || !(f.angleLeft < 0 && f.angleRight > 0 &&
                f.angleDown < 0 && f.angleUp > 0) ||
                f.angleUp >= 1.5707963f || f.angleDown <= -1.5707963f ||
                f.angleRight >= 1.5707963f || f.angleLeft <= -1.5707963f) return false;
        if (f.angleUp > half) half = f.angleUp;
        if (-f.angleDown > half) half = -f.angleDown;
    }
    for (int i = 0; i < 2; ++i) {
        views[i].fov.angleUp = half;
        views[i].fov.angleDown = -half;
    }
    return true;
}

XrResult xrLocateViews(XrSession session, const XrViewLocateInfo *info, XrViewState *state,
                       uint32_t capacity, uint32_t *count, XrView *views) {
    REQUIRE(xrLocateViews);
    pthread_mutex_lock(&stereo_lock);
    uint64_t epoch = xr.epoch;
    pthread_mutex_unlock(&stereo_lock);
    XrResult rc = real_xrLocateViews(session, info, state, capacity, count, views);
    const XrViewStateFlags valid = XR_VIEW_STATE_POSITION_VALID_BIT | XR_VIEW_STATE_ORIENTATION_VALID_BIT;
    int angles[5] = {0};
    pthread_mutex_lock(&stereo_lock);
    if (session && session == xr.session && epoch == xr.epoch) {
        xr.time = 0;
        bool stereo = rc == XR_SUCCESS && info && xr.view && info->space == xr.view &&
                info->viewConfigurationType == XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO &&
                info->displayTime > 0 && state &&
                count && *count == 2 && capacity >= 2 && views &&
                views[0].type == XR_TYPE_VIEW && views[1].type == XR_TYPE_VIEW;
        if (stereo) {
            XrFovf left = views[0].fov, right = views[1].fov;
            if (video_frustum(views) && !xr.logged_fov) {
                xr.logged_fov = true;
                angles[0] = (int)(1000 * left.angleUp + 0.5f);
                angles[1] = (int)(-1000 * left.angleDown + 0.5f);
                angles[2] = (int)(1000 * right.angleUp + 0.5f);
                angles[3] = (int)(-1000 * right.angleDown + 0.5f);
                angles[4] = (int)(1000 * views[0].fov.angleUp + 0.5f);
            }
        }
        if (stereo && !xr.inactive && (state->viewStateFlags & valid) == valid &&
                usable_pose(views[0].pose) && usable_pose(views[1].pose) &&
                views[0].pose.position.x < 0 && views[1].pose.position.x > 0 &&
                usable_fov(views[0].fov) && usable_fov(views[1].fov)) {
            xr.time = info->displayTime;
            for (int i = 0; i < 2; i++) {
                xr.eye[i] = views[i].pose;
                xr.fov[i] = views[i].fov;
            }
        }
    }
    pthread_mutex_unlock(&stereo_lock);
    if (angles[4]) LOG("vertical mrad: %d/%d %d/%d -> %d",
                       angles[0], angles[1], angles[2], angles[3], angles[4]);
    return rc;
}

// A nearby real VIEW-in-floor sample corroborates the reference space.
// Tolerate prediction and interpolation. Never replace a delayed image pose
// with the user's newest pose. Only a short history remains in process memory.
static bool floor_origin(XrTime time, XrPosef video) {
    bool corroborated = false;
    for (unsigned i = 0; i < sizeof(xr.head) / sizeof(xr.head[0]); ++i) {
        const HeadSample *s = &xr.head[(xr.next - 1u - i) % (sizeof(xr.head) / sizeof(xr.head[0]))];
        if (s->time <= 0 || time - s->time > 200000000 || s->time - time > 100000000) continue;
        if (!memcmp(&s->pose, &video, sizeof(video))) {
            ++xr.counts.same;
            if (time - s->time > 14000000) ++xr.counts.earlier;
            if (s->time - time > 14000000) ++xr.counts.later;
            return true;
        }
        if (corroborated) continue;
        float x = video.position.x - s->pose.position.x;
        float y = video.position.y - s->pose.position.y;
        float z = video.position.z - s->pose.position.z;
        XrQuaternionf a = video.orientation, b = s->pose.orientation;
        float dot = a.x*b.x + a.y*b.y + a.z*b.z + a.w*b.w;
        if (x*x + y*y + z*z <= 0.05f*0.05f && fabsf(dot) > 0.9659f) corroborated = true;
    }
    return corroborated;
}

enum StereoResult { RESTORED, SEPARATE, UNMATCHED, UNKNOWN_ORIGIN, INVALID };

static enum StereoResult adapt_projection(XrTime time, XrCompositionLayerProjection *layer,
                                         XrCompositionLayerProjectionView out[2]) {
    if (xr.inactive || !xr.time || xr.time != time || !xr.floor || !xr.projection ||
            layer->space != xr.projection || xr.floor == xr.projection) return UNMATCHED;
    const XrCompositionLayerProjectionView *views = layer->views;
    if (!views || layer->viewCount != 2) return INVALID;
    for (int i = 0; i < 2; ++i) {
        if (views[i].type != XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW ||
                !usable_pose(views[i].pose) || !views[i].subImage.swapchain ||
                memcmp(&views[i].fov, &xr.fov[i], sizeof(XrFovf)) != 0) return INVALID;
    }
    if (memcmp(&views[0].pose, &views[1].pose, sizeof(XrPosef)) != 0) return SEPARATE;
    if (!floor_origin(time, views[0].pose)) return UNKNOWN_ORIGIN;
    for (int i = 0; i < 2; ++i) {
        out[i] = views[i];
        out[i].pose = eye_pose(views[i].pose, xr.eye[i]);
        if (!usable_pose(out[i].pose)) return INVALID;
    }
    layer->space = xr.floor;
    layer->views = out;
    return RESTORED;
}

static void finish_views(XrSession session, XrTime time, XrCompositionLayerProjection *layer,
                         XrCompositionLayerProjectionView out[2]) {
    static const char *const labels[] = {
        "floor and eyes restored", "separate views", "no matching view",
        "unconfirmed origin", "invalid projection"
    };
    const char *label = NULL;
    ProjectionCounts completed = {0};
    pthread_mutex_lock(&stereo_lock);
    if (session && xr.session == session) {
        if (layer && layer->viewCount == 2) {
            enum StereoResult status = adapt_projection(time, layer, out);
            if (!xr.inactive) {
                xr.counts.restored += status == RESTORED;
                xr.counts.unknown += status == UNKNOWN_ORIGIN;
                if (++xr.counts.frames == 360) {
                    completed = xr.counts;
                    xr.counts = (ProjectionCounts){0};
                }
            }
            if (!(xr.reported & (1u << status))) {
                xr.reported |= 1u << status;
                label = labels[status];
            }
        }
        xr.time = 0;
    }
    pthread_mutex_unlock(&stereo_lock);
    if (label) LOG("stereo: %s", label);
    if (completed.frames)
        LOG("stereo 360: restored=%u exact=%u earlier=%u later=%u origin_miss=%u",
            completed.restored, completed.same, completed.earlier, completed.later, completed.unknown);
}
