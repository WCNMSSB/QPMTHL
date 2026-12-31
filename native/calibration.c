/* Stock Swift VST views in OpenXR. No radio, calibration solver or body pose inference. */
#include "calibration.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>

#define COUNT(a) ((uint32_t)(sizeof(a)/sizeof((a)[0])))
#define REQUIRE(op) do { XrResult r_=(op); if (r_!=XR_SUCCESS) {cal_log(#op,r_); return false;} } while (0)
#define STEREO XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO
#define LAYER(ptr) ((const XrCompositionLayerBaseHeader *)(ptr))
static const XrPosef identity={.orientation={0,0,0,1}};
static const XrSpaceLocationFlags pose_flags = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT |
    XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT |
    XR_SPACE_LOCATION_POSITION_TRACKED_BIT;

typedef struct {
    bool active, hit, held, cancel, armed;
    float u,v;
} Hand;

typedef struct {
    CalHost *host;
    XrEnvironmentBlendMode blend;
    XrSpace world, view, aim[2];
    XrActionSet actions;
    XrAction point, click, back;
    XrPath hand[2];
    Hand hands[2];
    int selected, revision;
    bool pressed, hover, cursor;
    float u,v;
    XrPassthroughFB passthrough;
    XrPassthroughLayerFB layer;
    PFN_xrDestroyPassthroughFB destroy_pass;
    PFN_xrDestroyPassthroughLayerFB destroy_layer;
    XrPosef front, foot;
    bool anchored, running, focused, ready, exiting, closed;
    XrTime relocate,head_valid_after;
    int64_t started, last_pose, exit_start;
    bool shown[2];
} Session;

static void head_source(Session *s,bool active,bool reset) {
    if (s->host->head_source)
        s->host->head_source(s->host,s->view,s->world,active,reset,s->head_valid_after);
}

static XrVector3f scale(XrVector3f a, float k) { return (XrVector3f){a.x*k,a.y*k,a.z*k}; }
static XrVector3f add(XrVector3f a, XrVector3f b) { return (XrVector3f){a.x+b.x,a.y+b.y,a.z+b.z}; }
static XrVector3f cross(XrVector3f a,XrVector3f b) {
    return (XrVector3f){a.y*b.z-a.z*b.y, a.z*b.x-a.x*b.z, a.x*b.y-a.y*b.x};
}
static XrVector3f rotate(XrQuaternionf q,XrVector3f v) {
    XrVector3f a={q.x,q.y,q.z}, t=scale(cross(a,v),2);
    return add(add(v,scale(t,q.w)),cross(a,t));
}
static XrVector3f forward(XrQuaternionf q) { return rotate(q,(XrVector3f){0,0,-1}); }
static double pitch(XrQuaternionf q) {
    XrVector3f v=forward(q);
    double d=atan2(v.y,hypot(v.x,v.z))*57.29577951308232;
    return d<0 ? d+360.0 : d;
}
static bool tracked(const XrSpaceLocation *loc) {
    if ((loc->locationFlags & pose_flags)!=pose_flags) return false;
    XrQuaternionf q=loc->pose.orientation;
    XrVector3f v=loc->pose.position;
    float len=q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w;
    return len>.99f && len<1.01f && isfinite(v.x) && isfinite(v.y) && isfinite(v.z);
}
static bool anchor(Session *s, XrPosef head) {
    XrVector3f f=forward(head.orientation);
    if (hypotf(f.x,f.z)<.05f) return false; /* yaw undefined while looking straight down */
    float half=atan2f(-f.x,-f.z)*.5f, y=sinf(half), w=cosf(half);
    XrQuaternionf yaw={0,y,0,w};
    f=forward(yaw);
    // Distances are UI dimensions in metres. Both origins are fixed until a recenter.
    s->front=(XrPosef){yaw,add(head.position,scale(f,1.25f))};
    s->front.position.y-=.10f;
    s->foot.position=add(head.position,scale(f,.32f));
    s->foot.position.y=.012f; /* relative to the runtime's floor, never assumed eye height */
    const float k=.7071067812f;
    s->foot.orientation=(XrQuaternionf){-w*k,y*k,y*k,w*k}; /* yaw * rotateX(-90) */
    s->anchored=true;
    return true;
}
static XrExtent2Df extent(const CalSurface *surface,int slot) {
    float w=slot==FRONT ? .86f : slot==FOOT ? .80f : .019f;
    return (XrExtent2Df){w,w*surface->height/surface->width};
}
static bool hit(XrPosef panel,XrExtent2Df size,XrPosef aim,float *u,float *v) {
    XrQuaternionf q=panel.orientation;
    XrQuaternionf inv={-q.x,-q.y,-q.z,q.w};
    XrVector3f from=rotate(inv,add(aim.position,scale(panel.position,-1)));
    XrVector3f dir=rotate(inv,forward(aim.orientation));
    if (from.z<=0 || dir.z>=-.0001f) return false;
    XrVector3f intersection=add(from,scale(dir,-from.z/dir.z));
    *u=.5f+intersection.x/size.width;
    *v=.5f-intersection.y/size.height;
    return *u>=0 && *u<1 && *v>=0 && *v<1;
}

static bool make_action(Session *s, XrAction *out,XrActionType type,const char *name) {
    XrActionCreateInfo a={.type=XR_TYPE_ACTION_CREATE_INFO,.actionType=type,
        .countSubactionPaths=2,.subactionPaths=s->hand};
    strcpy(a.actionName,name);
    strcpy(a.localizedActionName,name);
    REQUIRE(xrCreateAction(s->actions,&a,out));
    return true;
}
static bool actions(Session *s) {
    XrInstance instance=s->host->instance;
    XrActionSetCreateInfo info={.type=XR_TYPE_ACTION_SET_CREATE_INFO,.actionSetName="calibration",
                              .localizedActionSetName="Tracker calibration"};
    REQUIRE(xrCreateActionSet(instance,&info,&s->actions));
    REQUIRE(xrStringToPath(instance,"/user/hand/left",&s->hand[0]));
    REQUIRE(xrStringToPath(instance,"/user/hand/right",&s->hand[1]));
    if (!make_action(s,&s->point,XR_ACTION_TYPE_POSE_INPUT,"aim") ||
        !make_action(s,&s->click,XR_ACTION_TYPE_FLOAT_INPUT,"trigger") ||
        !make_action(s,&s->back,XR_ACTION_TYPE_BOOLEAN_INPUT,"cancel")) return false;
    const char *paths[]={"/user/hand/left/input/aim/pose","/user/hand/right/input/aim/pose",
        "/user/hand/left/input/trigger/value","/user/hand/right/input/trigger/value",
        "/user/hand/left/input/y/click","/user/hand/right/input/b/click"};
    XrActionSuggestedBinding bindings[6]={0};
    for (unsigned i=0;i<COUNT(paths);++i) {
        bindings[i].action = i<2 ? s->point : i<4 ? s->click : s->back;
        REQUIRE(xrStringToPath(instance,paths[i],&bindings[i].binding));
    }
    XrInteractionProfileSuggestedBinding suggested={.type=XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING,
        .countSuggestedBindings=COUNT(bindings),.suggestedBindings=bindings};
    REQUIRE(xrStringToPath(instance,"/interaction_profiles/oculus/touch_controller",&suggested.interactionProfile));
    REQUIRE(xrSuggestInteractionProfileBindings(instance,&suggested));
    XrSessionActionSetsAttachInfo attach={.type=XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO,
        .countActionSets=1,.actionSets=&s->actions};
    REQUIRE(xrAttachSessionActionSets(s->host->session,&attach));
    for (unsigned i=0;i<2;i++) {
        XrActionSpaceCreateInfo a={.type=XR_TYPE_ACTION_SPACE_CREATE_INFO,.action=s->point,
            .subactionPath=s->hand[i],.poseInActionSpace=identity};
        REQUIRE(xrCreateActionSpace(s->host->session,&a,&s->aim[i]));
    }
    return true;
}

static bool release_pointer(Session *s) {
    bool ok=true;
    if (s->pressed || s->hover)
        ok=cal_pointer(s->host,s->revision,s->pressed ? CANCEL : LEAVE,s->u,s->v);
    s->pressed=s->hover=s->cursor=false;
    return ok;
}
static bool stop_input(Session *s) {
    for (unsigned i=0;i<2;i++) s->hands[i]=(Hand){0};
    return release_pointer(s);
}

static bool input(Session *s,XrTime time) {
    CalSurface *front=&s->host->surface[FRONT];
    if (front->revision!=s->revision) {
        if (!stop_input(s)) return false;
        s->revision=front->revision;
    }
    XrActiveActionSet active={.actionSet=s->actions};
    XrActionsSyncInfo sync={.type=XR_TYPE_ACTIONS_SYNC_INFO,.countActiveActionSets=1,.activeActionSets=&active};
    XrResult result=xrSyncActions(s->host->session,&sync);
    if (result==XR_SESSION_NOT_FOCUSED) {
        s->exiting=true;
        return stop_input(s);
    }
    if (result!=XR_SUCCESS) { cal_log("sync",result); return false; }
    int edge=-1;
    for (int i=0;i<2;++i) {
        Hand *h=&s->hands[i];
        XrActionStateGetInfo info={.type=XR_TYPE_ACTION_STATE_GET_INFO,.subactionPath=s->hand[i],.action=s->back};
        XrActionStateBoolean back={.type=XR_TYPE_ACTION_STATE_BOOLEAN};
        REQUIRE(xrGetActionStateBoolean(s->host->session,&info,&back));
        if (back.isActive && back.currentState && back.changedSinceLastSync && !h->cancel && h->active)
            s->exiting=true;
        h->cancel=back.isActive && back.currentState;
        info.action=s->click;
        XrActionStateFloat trigger={.type=XR_TYPE_ACTION_STATE_FLOAT};
        REQUIRE(xrGetActionStateFloat(s->host->session,&info,&trigger));
        info.action=s->point;
        XrActionStatePose pose={.type=XR_TYPE_ACTION_STATE_POSE};
        REQUIRE(xrGetActionStatePose(s->host->session,&info,&pose));
        XrSpaceLocation loc={.type=XR_TYPE_SPACE_LOCATION};
        if (pose.isActive) REQUIRE(xrLocateSpace(s->aim[i],s->world,time,&loc));
        h->active=trigger.isActive && tracked(&loc) && isfinite(trigger.currentState);
        h->hit=h->active && front->visible &&
            hit(s->front,extent(front,FRONT),loc.pose,&h->u,&h->v);
        bool was=h->held;
        h->held=h->active && trigger.currentState>(was ? .35f : .65f);
        if (!h->active) h->armed=false;
        else if (trigger.currentState<=.35f) h->armed=true;
        if (h->held && !was && h->armed && h->hit) edge=i;
    }
    if (s->exiting || !front->visible) return release_pointer(s);
    if (!s->pressed) {
        if (edge>=0) s->selected=edge;
        else if (!s->hands[s->selected].hit) s->selected=1-s->selected;
    }
    Hand *h=&s->hands[s->selected];
    if (!h->hit) return release_pointer(s);
    s->cursor=true;
    s->u=h->u;
    s->v=h->v;
    int action=HOVER;
    if (s->pressed) action=h->held ? MOVE : UP;
    else if (edge==s->selected) action=DOWN;
    s->pressed=action==DOWN || action==MOVE;
    s->hover=action==HOVER;
    return cal_pointer(s->host,s->revision,action,h->u,h->v);
}

static bool spaces(Session *s) {
    XrReferenceSpaceCreateInfo info={.type=XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW,.poseInReferenceSpace=identity};
    REQUIRE(xrCreateReferenceSpace(s->host->session,&info,&s->view));
    if (s->host->local_floor) {
        info.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT;
        XrResult r=xrCreateReferenceSpace(s->host->session,&info,&s->world);
        if (r==XR_SUCCESS) { cal_log("local_floor",0); return true; }
        if (r!=XR_ERROR_REFERENCE_SPACE_UNSUPPORTED) { cal_log("local_floor_failed",r); return false; }
    }
    info.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_STAGE;
    REQUIRE(xrCreateReferenceSpace(s->host->session,&info,&s->world));
    cal_log("stage",0);
    return true;
}
static bool passthrough(Session *s) {
    PFN_xrCreatePassthroughFB create=NULL;
    PFN_xrCreatePassthroughLayerFB create_layer=NULL;
    XrInstance instance=s->host->instance;
#define PROC(name,var) do { PFN_xrVoidFunction fn=NULL; \
    REQUIRE(xrGetInstanceProcAddr(instance,#name,&fn)); if (!fn) return false; \
    var=(PFN_##name)fn; } while(0)
    PROC(xrCreatePassthroughFB,create);
    PROC(xrCreatePassthroughLayerFB,create_layer);
    PROC(xrDestroyPassthroughFB,s->destroy_pass);
    PROC(xrDestroyPassthroughLayerFB,s->destroy_layer);
#undef PROC
    XrSystemPassthroughPropertiesFB capability={.type=XR_TYPE_SYSTEM_PASSTHROUGH_PROPERTIES_FB};
    XrSystemProperties properties={.type=XR_TYPE_SYSTEM_PROPERTIES,.next=&capability};
    REQUIRE(xrGetSystemProperties(instance,s->host->system,&properties));
    if (!capability.supportsPassthrough || properties.graphicsProperties.maxLayerCount<4) {
        cal_log("passthrough_unavailable",0);
        return false;
    }
    XrEnvironmentBlendMode modes[8];
    uint32_t count=0;
    REQUIRE(xrEnumerateEnvironmentBlendModes(instance,s->host->system,STEREO,COUNT(modes),&count,modes));
    // The reconstruction layer supplies the camera background. Android never reads camera images.
    for (uint32_t i=0;i<count;i++) {
        if (modes[i]==XR_ENVIRONMENT_BLEND_MODE_OPAQUE) { s->blend=modes[i]; break; }
        if (modes[i]==XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND) s->blend=modes[i];
    }
    if (!s->blend) return false;
    XrPassthroughCreateInfoFB pi={.type=XR_TYPE_PASSTHROUGH_CREATE_INFO_FB,
        .flags=XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB};
    REQUIRE(create(s->host->session,&pi,&s->passthrough));
    XrPassthroughLayerCreateInfoFB li={.type=XR_TYPE_PASSTHROUGH_LAYER_CREATE_INFO_FB,
        .passthrough=s->passthrough,.flags=XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB,
        .purpose=XR_PASSTHROUGH_LAYER_PURPOSE_RECONSTRUCTION_FB};
    REQUIRE(create_layer(s->host->session,&li,&s->layer));
    return true;
}

static XrCompositionLayerQuad quad(Session *s,int slot) {
    CalSurface *surface=&s->host->surface[slot];
    XrPosef pose=slot==FOOT ? s->foot : s->front;
    if (slot==CURSOR) {
        XrExtent2Df size=extent(&s->host->surface[FRONT],FRONT);
        XrVector3f p={(s->u-.5f)*size.width,(.5f-s->v)*size.height,.002f};
        pose.position=add(pose.position,rotate(pose.orientation,p));
    }
    return (XrCompositionLayerQuad){.type=XR_TYPE_COMPOSITION_LAYER_QUAD,
        .layerFlags=XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT,.space=s->world,
        .eyeVisibility=XR_EYE_VISIBILITY_BOTH,.pose=pose,.size=extent(surface,slot),
        .subImage={.swapchain=surface->chain,.imageRect={.extent={surface->width,surface->height}}}};
}

static bool compose(Session *s,const XrFrameState *state) {
    CalHost *h=s->host;
    XrCompositionLayerPassthroughFB background={.type=XR_TYPE_COMPOSITION_LAYER_PASSTHROUGH_FB,
        .layerHandle=s->layer,.space=XR_NULL_HANDLE};
    XrCompositionLayerQuad quads[SURFACE_COUNT];
    const XrCompositionLayerBaseHeader *layers[4]={LAYER(&background)};
    XrFrameEndInfo end={.type=XR_TYPE_FRAME_END_INFO,.displayTime=state->predictedDisplayTime,
        .environmentBlendMode=s->blend,.layers=layers};
    bool ok=true, valid=false, submitted[2]={false,false};
    if (state->shouldRender && !s->exiting) {
        end.layerCount=1;
        if (s->relocate && end.displayTime>=s->relocate) {
            s->anchored=false;
            s->relocate=0;
            ok=cal_pitch(h,NAN) && stop_input(s);
        }
        if (s->focused && ok) {
            XrSpaceLocation head={.type=XR_TYPE_SPACE_LOCATION};
            XrResult r=xrLocateSpace(s->view,s->world,end.displayTime,&head);
            if (r!=XR_SUCCESS) { cal_log("head_failed",r); ok=false; }
            valid=ok && tracked(&head) && (s->anchored || anchor(s,head.pose));
            if (valid) {
                s->last_pose=cal_millis();
                ok=cal_pitch(h,pitch(head.pose.orientation));
                if (ok && s->ready) ok=cal_render(h) && input(s,end.displayTime);
                if (ok && s->ready && !s->exiting) {
                    const int order[]={FOOT,FRONT,CURSOR};
                    for (int i=0;i<SURFACE_COUNT;i++) {
                        int slot=order[i];
                        if (!h->surface[slot].visible || (slot==CURSOR && !s->cursor)) continue;
                        quads[slot]=quad(s,slot);
                        layers[end.layerCount++]=LAYER(&quads[slot]);
                        if (slot!=CURSOR) submitted[slot]=true;
                    }
                }
            }
        }
    }
    if (!valid || s->exiting || !ok) ok=cal_pitch(h,NAN) && stop_input(s) && ok;
    head_source(s,valid && s->focused && !s->exiting && !s->relocate && ok,false);
    if (!ok) end.layerCount=0;
    // Even on a UI/pose error, pair the successful begin with an empty end.
    REQUIRE(xrEndFrame(h->session,&end));
    if (!ok) return false;
    if (valid && !s->ready && !cal_cancelled(h)) {
        // First accepted focused passthrough frame, before any stock showVST side effects.
        cal_log("passthrough_frame",0);
        s->ready=true;
        if (!cal_ready(h)) return false;
    }
    for (int i=0;i<2;i++) {
        if (submitted[i] && !s->shown[i]) {
            cal_log(i==FRONT ? "front_frame" : "foot_frame",0);
            s->shown[i]=true;
        }
    }
    return true;
}
static bool events(Session *s) {
    while (true) {
        XrEventDataBuffer event={.type=XR_TYPE_EVENT_DATA_BUFFER};
        XrResult r=xrPollEvent(s->host->instance,&event);
        if (r==XR_EVENT_UNAVAILABLE) return true;
        if (r!=XR_SUCCESS) { cal_log("poll",r); return false; }
        if (event.type==XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING) {
            cal_log("instance_lost",-1);
            return false;
        }
        if (event.type==XR_TYPE_EVENT_DATA_PASSTHROUGH_STATE_CHANGED_FB) {
            const XrEventDataPassthroughStateChangedFB *change=(const void *)&event;
            if (change->flags & (XR_PASSTHROUGH_STATE_CHANGED_REINIT_REQUIRED_BIT_FB |
                    XR_PASSTHROUGH_STATE_CHANGED_NON_RECOVERABLE_ERROR_BIT_FB |
                    XR_PASSTHROUGH_STATE_CHANGED_RECOVERABLE_ERROR_BIT_FB)) {
                cal_log("passthrough_lost",0);
                return false;
            }
        } else if (event.type==XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
            const XrEventDataReferenceSpaceChangePending *change=(const void *)&event;
            if (change->session==s->host->session) {
                s->relocate=change->changeTime;
                if (change->changeTime>s->head_valid_after) s->head_valid_after=change->changeTime;
                head_source(s,false,true);
                if (!cal_pitch(s->host,NAN) || !stop_input(s)) return false;
            }
        } else if (event.type==XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
            const XrEventDataSessionStateChanged *change=(const void *)&event;
            if (change->session!=s->host->session) continue;
            cal_log("state",change->state);
            bool focused=change->state==XR_SESSION_STATE_FOCUSED;
            if (!focused) head_source(s,false,false);
            if (s->focused && !focused) {
                if (!cal_pitch(s->host,NAN) || !stop_input(s)) return false;
                if (s->ready) s->exiting=true;
            }
            s->focused=focused;
            switch (change->state) {
                case XR_SESSION_STATE_READY: {
                    XrSessionBeginInfo info={.type=XR_TYPE_SESSION_BEGIN_INFO,.primaryViewConfigurationType=STEREO};
                    REQUIRE(xrBeginSession(change->session,&info));
                    s->running=true;
                    break;
                }
                case XR_SESSION_STATE_STOPPING:
                    if (s->running) REQUIRE(xrEndSession(change->session));
                    s->running=false;
                    s->closed=true;
                    return true;
                case XR_SESSION_STATE_LOSS_PENDING:
                    return false;
                case XR_SESSION_STATE_EXITING:
                    s->closed=true;
                    return true;
                default: break;
            }
        }
    }
}

static bool loop(Session *s) {
    s->started=cal_millis();
    while (events(s)) {
        if (s->closed) return true;
        if (cal_cancelled(s->host)) s->exiting=true;
        int64_t now=cal_millis();
        if (s->exiting) {
            if (!s->running) return true;
            if (!s->exit_start) {
                REQUIRE(xrRequestExitSession(s->host->session));
                s->exit_start=now;
                continue; /* Drain a queued STOPPING before waiting for another frame. */
            }
            if (now-s->exit_start>1000) return true;
        } else if (!s->ready && now-s->started>10000) {
            cal_log("startup_timeout",-1);
            return false;
        } else if (s->ready && now-s->last_pose>1500) {
            cal_log("pose_timeout",-1);
            return false;
        } else if (s->ready && !s->shown[FRONT] && now-s->started>15000) {
            cal_log("panel_timeout",-1);
            return false;
        }
        if (!s->running) { cal_idle(); continue; }
        XrFrameWaitInfo wait={.type=XR_TYPE_FRAME_WAIT_INFO};
        XrFrameState state={.type=XR_TYPE_FRAME_STATE};
        REQUIRE(xrWaitFrame(s->host->session,&wait,&state));
        XrFrameBeginInfo begin={.type=XR_TYPE_FRAME_BEGIN_INFO};
        XrResult r=xrBeginFrame(s->host->session,&begin);
        if (r!=XR_SUCCESS && r!=XR_FRAME_DISCARDED) { cal_log("begin",r); return false; }
        if (!compose(s,&state)) return false;
    }
    return false;
}

bool cal_run(CalHost *host) {
    Session s={.host=host,.selected=1};
    bool ok=spaces(&s);
    if (ok) { cal_log("spaces_ready",0); ok=actions(&s); }
    if (ok) { cal_log("actions_ready",0); ok=passthrough(&s); }
    if (ok) { cal_log("passthrough_ready",0); ok=loop(&s); }
    head_source(&s,false,true);
    cal_pitch(host,NAN);
    stop_input(&s);
    if (s.layer) s.destroy_layer(s.layer);
    if (s.passthrough) s.destroy_pass(s.passthrough);
    for (unsigned i=0;i<2;i++) if (s.aim[i]) xrDestroySpace(s.aim[i]);
    if (s.view) xrDestroySpace(s.view);
    if (s.world) xrDestroySpace(s.world);
    if (s.actions) xrDestroyActionSet(s.actions);
    return ok;
}
