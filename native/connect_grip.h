// Connect 10.6.6 sends its hand_pose action straight to the PC. Touch's
// pointer origin is not the center of the grip. Keep the aim direction
// but use a second, real action for the position and linear velocity.
#include <math.h>

typedef struct {
    XrSpace aim, grip;
    unsigned samples, below, above;
} HandSpaces;

typedef struct {
    XrActionSet set;
    XrAction aim, grip;
    XrPath sub[2];
    XrSession session;
    bool bound;
    HandSpaces hands[2];
} GripState;

static pthread_mutex_t grip_lock = PTHREAD_MUTEX_INITIALIZER;
static GripState touch;

static void forget_grip_actions(void) {
    pthread_mutex_lock(&grip_lock);
    touch = (GripState){0};
    pthread_mutex_unlock(&grip_lock);
}

static void forget_grip_session(XrSession session) {
    pthread_mutex_lock(&grip_lock);
    if (touch.session == session) {
        touch.session = XR_NULL_HANDLE;
        memset(touch.hands, 0, sizeof(touch.hands));
    }
    pthread_mutex_unlock(&grip_lock);
}

XrResult xrCreateAction(XrActionSet set, const XrActionCreateInfo *info, XrAction *out) {
    REQUIRE(xrCreateAction);
    XrResult rc = real_xrCreateAction(set, info, out);
    if (rc != XR_SUCCESS || !info || !out || info->next ||
        info->actionType != XR_ACTION_TYPE_POSE_INPUT || strcmp(info->actionName, "hand_pose") ||
        info->countSubactionPaths != 2 || !info->subactionPaths) return rc;
    XrActionCreateInfo clone = *info;
    memset(clone.actionName, 0, sizeof(clone.actionName));
    memset(clone.localizedActionName, 0, sizeof(clone.localizedActionName));
    memcpy(clone.actionName, "qph_touch_grip", sizeof("qph_touch_grip"));
    memcpy(clone.localizedActionName, "Touch grip position", sizeof("Touch grip position"));
    XrAction grip = XR_NULL_HANDLE;
    XrResult extra = real_xrCreateAction(set, &clone, &grip);
    LOG("Touch grip action=%d", extra);
    if (extra == XR_SUCCESS) {
        pthread_mutex_lock(&grip_lock);
        touch = (GripState){ .set = set, .aim = *out, .grip = grip,
            .sub = { info->subactionPaths[0], info->subactionPaths[1] } };
        pthread_mutex_unlock(&grip_lock);
    }
    return rc;
}

XrResult xrDestroyAction(XrAction action) {
    REQUIRE(xrDestroyAction);
    XrResult rc = real_xrDestroyAction(action);
    if (rc != XR_SUCCESS) return rc;
    XrAction paired = XR_NULL_HANDLE;
    pthread_mutex_lock(&grip_lock);
    if (action && action == touch.aim) {
        paired = touch.grip;
        touch = (GripState){0};
    }
    pthread_mutex_unlock(&grip_lock);
    if (paired) real_xrDestroyAction(paired);
    return rc;
}

XrResult xrDestroyActionSet(XrActionSet set) {
    REQUIRE(xrDestroyActionSet);
    XrResult rc = real_xrDestroyActionSet(set);
    if (rc == XR_SUCCESS) {
        pthread_mutex_lock(&grip_lock);
        if (set == touch.set) touch = (GripState){0};
        pthread_mutex_unlock(&grip_lock);
    }
    return rc;
}

static XrResult suggest_with_grip(XrInstance instance, XrInteractionProfileSuggestedBinding *info,
                                  XrActionSuggestedBinding *items) {
    pthread_mutex_lock(&grip_lock);
    XrAction aim = touch.aim, grip = touch.grip;
    pthread_mutex_unlock(&grip_lock);
    uint32_t original = info->countSuggestedBindings;
    if (!grip) return real_xrSuggestInteractionProfileBindings(instance, info);
    static const char *const paths[2] = {
        "/user/hand/left/input/grip/pose", "/user/hand/right/input/grip/pose"
    };
    unsigned matched = 0;
    for (uint32_t i = 0; i < original; ++i) {
        if (items[i].action != aim) continue;
        char name[XR_MAX_PATH_LENGTH];
        uint32_t len;
        if (real_xrPathToString(instance, items[i].binding, sizeof(name), &len, name) != XR_SUCCESS)
            continue;
        if (!strcmp(name, "/user/hand/left/input/aim/pose")) matched |= 1;
        if (!strcmp(name, "/user/hand/right/input/aim/pose")) matched |= 2;
    }
    if (matched == 3) {
        for (unsigned i = 0; i < 2; ++i) {
            XrPath path;
            if (real_xrStringToPath(instance, paths[i], &path) != XR_SUCCESS) {
                info->countSuggestedBindings = original;
                break;
            }
            items[info->countSuggestedBindings++] = (XrActionSuggestedBinding){ grip, path };
        }
    }
    XrResult rc = real_xrSuggestInteractionProfileBindings(instance, info);
    if (info->countSuggestedBindings > original && (rc == XR_ERROR_PATH_UNSUPPORTED ||
        rc == XR_ERROR_VALIDATION_FAILURE || rc == XR_ERROR_LIMIT_REACHED ||
        rc == XR_ERROR_ACTION_TYPE_MISMATCH || rc == XR_ERROR_PATH_INVALID)) {
        info->countSuggestedBindings = original;
        rc = real_xrSuggestInteractionProfileBindings(instance, info);
    }
    if (rc == XR_SUCCESS) {
        pthread_mutex_lock(&grip_lock);
        if (touch.grip == grip) touch.bound = info->countSuggestedBindings == original + 2;
        pthread_mutex_unlock(&grip_lock);
    }
    return rc;
}

XrResult xrCreateActionSpace(XrSession session, const XrActionSpaceCreateInfo *info, XrSpace *out) {
    REQUIRE(xrCreateActionSpace);
    XrResult rc = real_xrCreateActionSpace(session, info, out);
    if (rc != XR_SUCCESS || !info || !out || info->next || !info->subactionPath) return rc;
    XrPosef p = info->poseInActionSpace;
    if (p.orientation.w != 1 || p.orientation.x || p.orientation.y || p.orientation.z ||
        p.position.x || p.position.y || p.position.z) return rc;
    pthread_mutex_lock(&grip_lock);
    int i = info->subactionPath == touch.sub[0] ? 0 : info->subactionPath == touch.sub[1] ? 1 : -1;
    bool want = i >= 0 && touch.bound && info->action == touch.aim &&
        (!touch.session || touch.session == session) && !touch.hands[i].aim;
    XrAction grip = touch.grip;
    pthread_mutex_unlock(&grip_lock);
    if (want && grip) {
        XrActionSpaceCreateInfo clone = *info;
        clone.action = grip;
        XrSpace paired = XR_NULL_HANDLE;
        XrResult extra = real_xrCreateActionSpace(session, &clone, &paired);
        LOG("Touch grip space %d=%d", i, extra);
        if (extra == XR_SUCCESS) {
            pthread_mutex_lock(&grip_lock);
            if (touch.grip == grip && (!touch.session || touch.session == session) && !touch.hands[i].aim) {
                touch.session = session;
                touch.hands[i] = (HandSpaces){ .aim = *out, .grip = paired };
                paired = XR_NULL_HANDLE;
            }
            pthread_mutex_unlock(&grip_lock);
            if (paired && real_xrDestroySpace) real_xrDestroySpace(paired);
        }
    }
    return rc;
}

static void destroy_grip_space(XrSpace space) {
    XrSpace paired = XR_NULL_HANDLE;
    pthread_mutex_lock(&grip_lock);
    for (int i = 0; i < 2; ++i) {
        if (touch.hands[i].aim == space) {
            paired = touch.hands[i].grip;
            touch.hands[i] = (HandSpaces){0};
        }
    }
    pthread_mutex_unlock(&grip_lock);
    if (paired) real_xrDestroySpace(paired);
}

static bool valid_vector(XrVector3f p) {
    return isfinite(p.x) && isfinite(p.y) && isfinite(p.z);
}

static void locate_grip(XrSpace space, XrSpace base, XrTime time, XrSpaceLocation *aim) {
    XrSpaceLocationFlags need = XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_POSITION_TRACKED_BIT;
    pthread_mutex_lock(&grip_lock);
    int i = touch.hands[0].aim == space ? 0 : touch.hands[1].aim == space ? 1 : -1;
    XrSpace paired = i >= 0 ? touch.hands[i].grip : XR_NULL_HANDLE;
    pthread_mutex_unlock(&grip_lock);
    if (!paired) return;
    if ((aim->locationFlags & (need | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT)) !=
        (need | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT) || !valid_vector(aim->pose.position)) {
        body_tracking_lost();
        return;
    }
    XrSpaceVelocity *velocity = aim->next;
    if (velocity && velocity->type != XR_TYPE_SPACE_VELOCITY) return;
    XrSpaceVelocity v = { .type = XR_TYPE_SPACE_VELOCITY };
    XrSpaceLocation grip = { .type = XR_TYPE_SPACE_LOCATION, .next = velocity ? &v : NULL };
    if (real_xrLocateSpace(paired, base, time, &grip) != XR_SUCCESS ||
        (grip.locationFlags & need) != need || !valid_vector(grip.pose.position)) {
        body_tracking_lost();
        return;
    }
    const XrSpaceLocationFlags orientation = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT |
        XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;
    if ((grip.locationFlags & orientation) != orientation) body_tracking_lost();

    pthread_mutex_lock(&grip_lock);
    HandSpaces *hand = &touch.hands[i];
    if (hand->aim == space && hand->grip == paired) {
        // Only aggregate direction counts, never coordinates, timestamps or serials.
        if (hand->samples < 120) {
            float dy = grip.pose.position.y - aim->pose.position.y;
            hand->above += dy > 0.003f;
            hand->below += dy < -0.003f;
            if (++hand->samples == 120)
                LOG("Touch grip %d: 120 tracked, lower=%u higher=%u", i, hand->below, hand->above);
        }
        aim->pose.position = grip.pose.position;
        if (velocity) {
            if ((v.velocityFlags & XR_SPACE_VELOCITY_LINEAR_VALID_BIT) && valid_vector(v.linearVelocity))
                velocity->linearVelocity = v.linearVelocity;
            else
                velocity->velocityFlags &= ~XR_SPACE_VELOCITY_LINEAR_VALID_BIT;
        }
    }
    pthread_mutex_unlock(&grip_lock);
}
