/* XR_MND_headless: no graphics binding, frame loop, presentation, or passthrough. */
#include "preview_xr.h"
#include <math.h>

#define CHECK(fn) do { XrResult r_=(fn); if (r_!=XR_SUCCESS) { preview_log(#fn,r_); return false; } } while (0)
static const XrPosef identity={.orientation={0,0,0,1}};
typedef struct {
    PreviewHost *host;
    XrActionSet set;
    XrAction grip;
    XrSpace floor, local, head, controllers[2];
    XrPath hands[2];
    XrTime recenter;
    bool running, focused, closed, logged_head, logged_hands;
} Window;

static bool setup(Window *w) {
    XrInstance instance=w->host->instance;
    XrSession session=w->host->session;
    XrReferenceSpaceCreateInfo space={.type=XR_TYPE_REFERENCE_SPACE_CREATE_INFO,.poseInReferenceSpace=identity,
                                     .referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW};
    CHECK(xrCreateReferenceSpace(session,&space,&w->head));
    space.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
    CHECK(xrCreateReferenceSpace(session,&space,&w->local));
    if (w->host->local_floor) {
        space.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT;
        XrResult r=xrCreateReferenceSpace(session,&space,&w->floor);
        if (r!=XR_SUCCESS && r!=XR_ERROR_REFERENCE_SPACE_UNSUPPORTED) return false;
    }
    if (!w->floor) {
        space.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_STAGE;
        CHECK(xrCreateReferenceSpace(session,&space,&w->floor));
        preview_log("stage",0);
    } else {
        preview_log("local_floor",0);
    }
    XrActionSetCreateInfo set={.type=XR_TYPE_ACTION_SET_CREATE_INFO,
        .actionSetName="preview",.localizedActionSetName="Tracker preview"};
    CHECK(xrCreateActionSet(instance,&set,&w->set));
    CHECK(xrStringToPath(instance,"/user/hand/left",&w->hands[0]));
    CHECK(xrStringToPath(instance,"/user/hand/right",&w->hands[1]));
    XrActionCreateInfo action={.type=XR_TYPE_ACTION_CREATE_INFO,.actionType=XR_ACTION_TYPE_POSE_INPUT,
        .actionName="grip",.localizedActionName="Grip pose",.countSubactionPaths=2,.subactionPaths=w->hands};
    CHECK(xrCreateAction(w->set,&action,&w->grip));
    XrActionSuggestedBinding pair[2]={{.action=w->grip},{.action=w->grip}};
    CHECK(xrStringToPath(instance,"/user/hand/left/input/grip/pose",&pair[0].binding));
    CHECK(xrStringToPath(instance,"/user/hand/right/input/grip/pose",&pair[1].binding));
    XrInteractionProfileSuggestedBinding bindings={.type=XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING,
        .countSuggestedBindings=2,.suggestedBindings=pair};
    CHECK(xrStringToPath(instance,"/interaction_profiles/oculus/touch_controller",&bindings.interactionProfile));
    CHECK(xrSuggestInteractionProfileBindings(instance,&bindings));
    XrSessionActionSetsAttachInfo attach={.type=XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO,
        .countActionSets=1,.actionSets=&w->set};
    CHECK(xrAttachSessionActionSets(session,&attach));
    for (int i=0;i<2;i++) {
        XrActionSpaceCreateInfo create={.type=XR_TYPE_ACTION_SPACE_CREATE_INFO,.action=w->grip,
            .poseInActionSpace=identity,.subactionPath=w->hands[i]};
        CHECK(xrCreateActionSpace(session,&create,&w->controllers[i]));
    }
    return true;
}

static bool locate(XrSpace target,XrSpace base,XrTime time,XrPosef *pose) {
    XrSpaceLocation loc={.type=XR_TYPE_SPACE_LOCATION};
    if (xrLocateSpace(target,base,time,&loc)!=XR_SUCCESS || !preview_location(&loc)) return false;
    *pose=loc.pose;
    return true;
}
static bool update(Window *w) {
    PreviewHost *h=w->host;
    PreviewSample sample={0};
    XrTime t;
    if (!preview_time(h->instance,&sample.ns,&t)) return false;
    if (w->recenter && t<w->recenter) return true;
    w->recenter=0;
    XrActiveActionSet active={.actionSet=w->set};
    XrActionsSyncInfo sync={.type=XR_TYPE_ACTIONS_SYNC_INFO,.countActiveActionSets=1,.activeActionSets=&active};
    XrResult r=xrSyncActions(h->session,&sync);
    if (r==XR_SESSION_NOT_FOCUSED) { preview_clear(h->id); return true; }
    if (r!=XR_SUCCESS) { preview_log("sync_failed",r); return false; }
    XrPosef floor;
    if (!locate(w->floor,w->local,t,&floor) || !locate(w->head,w->local,t,&sample.head) ||
        fabsf(floor.orientation.x)>.001f || fabsf(floor.orientation.z)>.001f) {
        preview_clear(h->id);
        return true;
    }
    sample.floor_y=floor.position.y;
    sample.hands=true;
    for (int i=0;i<2;i++) {
        XrActionStateGetInfo get={.type=XR_TYPE_ACTION_STATE_GET_INFO,
                                 .action=w->grip,.subactionPath=w->hands[i]};
        XrActionStatePose state={.type=XR_TYPE_ACTION_STATE_POSE};
        CHECK(xrGetActionStatePose(h->session,&get,&state));
        if (!state.isActive || !locate(w->controllers[i],w->local,t,&sample.grip[i]) ||
            !locate(w->controllers[i],w->floor,t,&sample.global[i])) sample.hands=false;
    }
    if (preview_publish(h->id,&sample)) {
        if (!w->logged_head) { w->logged_head=true; preview_log("head_floor",0); }
        if (sample.hands && !w->logged_hands) { w->logged_hands=true; preview_log("grips",0); }
    }
    return true;
}

static bool poll(Window *w) {
    for (;;) {
        XrEventDataBuffer event={.type=XR_TYPE_EVENT_DATA_BUFFER};
        XrResult r=xrPollEvent(w->host->instance,&event);
        if (r==XR_EVENT_UNAVAILABLE) return true;
        if (r!=XR_SUCCESS || event.type==XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING) return false;
        if (event.type==XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
            const XrEventDataReferenceSpaceChangePending *e=(const void *)&event;
            if (e->session!=w->host->session) continue;
            preview_clear(w->host->id);
            w->recenter=e->changeTime;
        } else if (event.type==XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
            const XrEventDataSessionStateChanged *e=(const void *)&event;
            if (e->session!=w->host->session) continue;
            w->focused=e->state==XR_SESSION_STATE_FOCUSED;
            if (!w->focused) preview_clear(w->host->id);
            if (e->state==XR_SESSION_STATE_READY) {
                XrSessionBeginInfo begin={.type=XR_TYPE_SESSION_BEGIN_INFO,
                    .primaryViewConfigurationType=XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO};
                CHECK(xrBeginSession(e->session,&begin));
                w->running=true;
            } else if (e->state==XR_SESSION_STATE_STOPPING || e->state==XR_SESSION_STATE_EXITING) {
                if (w->running && e->state==XR_SESSION_STATE_STOPPING) CHECK(xrEndSession(e->session));
                w->running=false;
                w->closed=true;
                return true;
            } else if (e->state==XR_SESSION_STATE_LOSS_PENDING) return false;
        }
    }
}
static bool pump(Window *w) {
    PreviewHost *h=w->host;
    int64_t last=preview_clock();
    while (preview_live(h->id)) {
        if (!poll(w)) return false;
        if (w->closed) return true;
        if (w->focused && w->running) {
            if (!update(w)) return false;
            last=preview_clock();
        } else if (preview_clock()-last>4000000000LL) return false;
        preview_wait();
    }
    if (w->running && xrRequestExitSession(h->session)==XR_SUCCESS) {
        int64_t end=preview_clock()+500000000;
        while (w->running && preview_clock()<end && poll(w)) preview_wait();
    }
    return true;
}
bool preview_loop(PreviewHost *host) {
    Window w={.host=host};
    bool ok=setup(&w) && pump(&w);
    preview_clear(host->id);
    for (int i=0;i<2;i++) if (w.controllers[i]) xrDestroySpace(w.controllers[i]);
    if (w.head) xrDestroySpace(w.head);
    if (w.local) xrDestroySpace(w.local);
    if (w.floor) xrDestroySpace(w.floor);
    if (w.set) xrDestroyActionSet(w.set);
    return ok;
}
