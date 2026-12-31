/* Host-only OpenXR runtime. It drives the same frame loop and headless sampler
 * as the shipped adapters. No PICO client, Android display or real data here. */
#include "calibration.h"
#include "preview_xr.h"
#undef NDEBUG
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

#define INSTANCE ((XrInstance)1)
#define SESSION ((XrSession)2)
#define SYSTEM ((XrSystemId)3)
#define SET ((XrActionSet)4)
#define ACTION(t) ((XrAction)(uintptr_t)(t))
#define SPACE(t) ((XrSpace)(uintptr_t)(t))
#define SWAP(i) ((XrSwapchain)(uintptr_t)(50+(i)))
#define PASS ((XrPassthroughFB)6)
#define LAYER ((XrPassthroughLayerFB)7)
#define NEAR(a,b) (fabs((a)-(b))<.0001)

enum Test { PLAY, STAGE, NO_FLOOR, NO_PASS, BAD_FRAME, NO_FOCUS, LOST_FOCUS, LOST_SYNC, LOST_POSE,
    LOST_PASS, RENDER_ERR, PUMP_WINDOW, PUMP_STAGE, PUMP_NO_FLOOR, PUMP_NO_FOCUS, PUMP_ERROR };
static struct {
    enum Test kind;
    bool window,attached,running,waited,begun,ended,requested,stage,floor,ready,head,grips,head_active;
    int events,frame,count,sets,spaces,pass,layers,down,drag,up,cancel,hover,leave,poses,ends,head_resets;
    bool startup_timeout,pose_timeout;
    int64_t ms,lease;
    XrTime time;
} t;
static void calibration_head(CalHost *host,XrSpace view,XrSpace floor,bool active,bool reset,XrTime validAfter) {
    assert(host->instance==INSTANCE && !t.window);
    if (active) assert(view==SPACE(1) && floor==SPACE(3) && t.running && t.frame>=3);
    if (active && validAfter) assert(t.time>=validAfter);
    if (reset) { assert(!active); ++t.head_resets; }
    t.head_active=active;
}
void cal_log(const char *name,int value) {
    if (!strcmp(name,"startup_timeout")) { assert(value<0); t.startup_timeout=true; }
    if (!strcmp(name,"pose_timeout")) { assert(value<0); t.pose_timeout=true; }
}
void preview_log(const char *name,int value) {
    if (!strcmp(name,"head_floor")) { assert(!value && !t.head); t.head=true; }
    if (!strcmp(name,"grips")) { assert(!value && t.head && !t.grips); t.grips=true; }
}
int64_t cal_millis(void) { return t.ms; }
void cal_idle(void) { assert(false); }
bool cal_cancelled(CalHost *h) { assert(h->session==SESSION); return t.kind==STAGE && t.frame==5; }
bool cal_ready(CalHost *h) {
    assert(!t.ready && t.ends==3 && t.frame==3 && !t.begun && h->session==SESSION);
    t.ready=true;
    return true;
}
bool cal_render(CalHost *h) {
    assert(t.ready && t.frame>=4);
    for (int i=0;i<SURFACE_COUNT;i++)
        h->surface[i]=(CalSurface){SWAP(i),1000,i==FRONT?500:1000,t.frame>=11?2:1,true};
    return t.kind!=RENDER_ERR;
}
bool cal_pitch(CalHost *h,double value) {
    assert(h->session==SESSION);
    if (!isnan(value)) {
        assert(NEAR(value,t.frame==14?315:0));
        ++t.poses;
    }
    return true;
}
bool cal_pointer(CalHost *h,int rev,int a,float u,float v) {
    assert(h->session==SESSION && t.ready && (rev==1 || rev==2));
    assert(u>=0 && u<1 && NEAR(v,.5));
    switch (a) {
    case DOWN: assert(t.frame==5 || t.frame==8 || t.frame==12); ++t.down; break;
    case MOVE: assert(t.frame==6 && NEAR(u,.75)); ++t.drag; break;
    case UP: assert(t.frame==7); ++t.up; break;
    case CANCEL: ++t.cancel; break;
    case HOVER: ++t.hover; break;
    case LEAVE: ++t.leave; break;
    default: assert(false);
    }
    return true;
}
XrResult xrCreateReferenceSpace(XrSession s,const XrReferenceSpaceCreateInfo *i,XrSpace *out) {
    assert(s==SESSION && i->poseInReferenceSpace.orientation.w==1);
    switch (i->referenceSpaceType) {
    case XR_REFERENCE_SPACE_TYPE_VIEW: *out=SPACE(1); break;
    case XR_REFERENCE_SPACE_TYPE_LOCAL: assert(t.window); *out=SPACE(2); break;
    case XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT:
        assert(!t.stage);
        t.floor=true;
        if (t.kind==STAGE || t.kind==PUMP_STAGE || t.kind==PUMP_NO_FLOOR)
            return XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
        *out=SPACE(3);
        break;
    case XR_REFERENCE_SPACE_TYPE_STAGE:
        t.stage=true;
        if (t.kind==NO_FLOOR || t.kind==PUMP_NO_FLOOR) return XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
        *out=SPACE(3);
        break;
    default: assert(false);
    }
    ++t.spaces;
    return XR_SUCCESS;
}
XrResult xrDestroySpace(XrSpace s) {
    assert(s && t.spaces>0 && (t.window || !t.head_active));
    --t.spaces;
    return XR_SUCCESS;
}
XrResult xrCreateActionSet(XrInstance x,const XrActionSetCreateInfo *i,XrActionSet *out) {
    assert(x==INSTANCE && !t.sets && !strcmp(i->actionSetName,t.window?"preview":"calibration"));
    ++t.sets;
    *out=SET;
    return XR_SUCCESS;
}
XrResult xrDestroyActionSet(XrActionSet set) {
    assert(set==SET && !t.spaces && t.sets==1);
    --t.sets;
    return XR_SUCCESS;
}
XrResult xrStringToPath(XrInstance x,const char *name,XrPath *out) {
    assert(x==INSTANCE);
    const char *paths[]={"/user/hand/left","/user/hand/right","/interaction_profiles/oculus/touch_controller",
        "/user/hand/left/input/aim/pose","/user/hand/right/input/aim/pose",
        "/user/hand/left/input/trigger/value","/user/hand/right/input/trigger/value",
        "/user/hand/left/input/y/click","/user/hand/right/input/b/click",
        "/user/hand/left/input/grip/pose","/user/hand/right/input/grip/pose"};
    for (unsigned j=0;j<sizeof(paths)/sizeof(paths[0]);j++) if (!strcmp(name,paths[j])) {
        *out=j+1;
        return XR_SUCCESS;
    }
    return XR_ERROR_PATH_UNSUPPORTED;
}
XrResult xrCreateAction(XrActionSet set,const XrActionCreateInfo *i,XrAction *out) {
    assert(set==SET && i->countSubactionPaths==2 && i->subactionPaths[0]==1 && i->subactionPaths[1]==2);
    ++t.count;
    *out=ACTION(i->actionType);
    return XR_SUCCESS;
}
XrResult xrSuggestInteractionProfileBindings(XrInstance x,const XrInteractionProfileSuggestedBinding *i) {
    assert(x==INSTANCE && i->interactionProfile==3 && i->countSuggestedBindings==(t.window?2u:6u));
    for (unsigned j=0;j<i->countSuggestedBindings;j++) {
        assert(i->suggestedBindings[j].binding==(t.window?10u:4u)+j);
        assert(i->suggestedBindings[j].action==ACTION(j<2?XR_ACTION_TYPE_POSE_INPUT:
                j<4?XR_ACTION_TYPE_FLOAT_INPUT:XR_ACTION_TYPE_BOOLEAN_INPUT));
    }
    return XR_SUCCESS;
}
XrResult xrAttachSessionActionSets(XrSession s,const XrSessionActionSetsAttachInfo *i) {
    assert(s==SESSION && i->countActionSets==1 && *i->actionSets==SET && !t.attached);
    assert(t.count==(t.window?1:3));
    t.attached=true;
    return XR_SUCCESS;
}
XrResult xrCreateActionSpace(XrSession s,const XrActionSpaceCreateInfo *i,XrSpace *out) {
    assert(s==SESSION && t.attached && i->action==ACTION(XR_ACTION_TYPE_POSE_INPUT));
    assert(i->poseInActionSpace.orientation.w==1 && (i->subactionPath==1 || i->subactionPath==2));
    *out=SPACE(i->subactionPath+3);
    ++t.spaces;
    return XR_SUCCESS;
}
XrResult xrSyncActions(XrSession s,const XrActionsSyncInfo *i) {
    assert(s==SESSION && t.attached && t.running && i->countActiveActionSets==1 && i->activeActionSets->actionSet==SET);
    if (t.kind==PUMP_ERROR && t.frame==2) return XR_ERROR_SESSION_LOST;
    if (t.kind==LOST_SYNC && t.frame==6) return XR_SESSION_NOT_FOCUSED;
    return t.window && t.frame==4 ? XR_SESSION_NOT_FOCUSED : XR_SUCCESS;
}
XrResult xrGetActionStatePose(XrSession s,const XrActionStateGetInfo *i,XrActionStatePose *out) {
    assert(s==SESSION && i->action==ACTION(XR_ACTION_TYPE_POSE_INPUT));
    out->isActive=!(i->subactionPath==1 && t.frame==(t.window?1:9));
    return XR_SUCCESS;
}
XrResult xrGetActionStateFloat(XrSession s,const XrActionStateGetInfo *i,XrActionStateFloat *out) {
    assert(s==SESSION && i->action==ACTION(XR_ACTION_TYPE_FLOAT_INPUT) && !t.window);
    out->isActive=true;
    if (i->subactionPath==2) out->currentState=t.frame==5?.8f:t.frame==6?.5f:t.frame==7?.3f:0;
    else out->currentState=(t.frame>=8 && t.frame<=10) || t.frame==12 || t.frame==13 ? .9f:0;
    return XR_SUCCESS;
}
XrResult xrGetActionStateBoolean(XrSession s,const XrActionStateGetInfo *i,XrActionStateBoolean *out) {
    assert(s==SESSION && i->action==ACTION(XR_ACTION_TYPE_BOOLEAN_INPUT) && !t.window);
    out->isActive=true;
    out->changedSinceLastSync=out->currentState=t.frame==15 && i->subactionPath==2;
    return XR_SUCCESS;
}
XrResult xrLocateSpace(XrSpace target,XrSpace base,XrTime time,XrSpaceLocation *loc) {
    assert(t.running && time==t.time);
    loc->locationFlags=15;
    loc->pose.orientation.w=1;
    if (t.window) {
        assert(base==SPACE(2) || (base==SPACE(3) && (target==SPACE(4) || target==SPACE(5))));
        if (target==SPACE(3)) {
            loc->pose.position.y=-1.625f;
            if (t.frame==2) loc->locationFlags=3;
            if (t.frame==8) loc->pose.orientation=(XrQuaternionf){.6f,0,0,.8f};
        } else if (target==SPACE(1)) loc->pose.position.y=.125f;
        else {
            assert(target==SPACE(4) || target==SPACE(5));
            loc->pose.position.x=target==SPACE(4)?-.25f:.125f;
            loc->pose.position.y=base==SPACE(2)?-.5f:1.125f;
            if (t.frame==3 && target==SPACE(5)) loc->locationFlags=7;
        }
    } else {
        assert(base==SPACE(3));
        loc->pose.position.x=t.frame>=13?1:0;
        if (target==SPACE(1)) {
            loc->pose.position.y=1.6f;
            if (t.frame==2 || (t.kind==LOST_POSE && t.frame>=6)) loc->locationFlags=3;
            if (t.frame==14) loc->pose.orientation=(XrQuaternionf){-.38268343f,0,0,.92387953f};
        } else {
            assert(target==SPACE(4) || target==SPACE(5));
            loc->pose.position.y=1.5f;
            if (t.frame==6) loc->pose.position.x=.215f;
        }
    }
    return XR_SUCCESS;
}
XrResult xrGetSystemProperties(XrInstance x,XrSystemId system,XrSystemProperties *out) {
    assert(x==INSTANCE && system==SYSTEM && !t.window);
    XrSystemPassthroughPropertiesFB *p=out->next;
    assert(p && p->type==XR_TYPE_SYSTEM_PASSTHROUGH_PROPERTIES_FB);
    p->supportsPassthrough=t.kind!=NO_PASS;
    out->graphicsProperties.maxLayerCount=4;
    return XR_SUCCESS;
}
XrResult xrEnumerateEnvironmentBlendModes(XrInstance x,XrSystemId system,XrViewConfigurationType type,
        uint32_t capacity,uint32_t *count,XrEnvironmentBlendMode *modes) {
    assert(x==INSTANCE && system==SYSTEM && !t.window && type==XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO);
    assert(capacity>=2);
    modes[0]=XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND;
    modes[1]=XR_ENVIRONMENT_BLEND_MODE_OPAQUE;
    *count=2;
    return XR_SUCCESS;
}
static XrResult pass_create(XrSession s,const XrPassthroughCreateInfoFB *i,XrPassthroughFB *out) {
    assert(s==SESSION && !t.pass && i->flags==XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB);
    *out=PASS;
    ++t.pass;
    return XR_SUCCESS;
}
static XrResult layer_create(XrSession s,const XrPassthroughLayerCreateInfoFB *i,XrPassthroughLayerFB *out) {
    assert(s==SESSION && t.pass && i->passthrough==PASS && i->purpose==XR_PASSTHROUGH_LAYER_PURPOSE_RECONSTRUCTION_FB);
    assert(i->flags==XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB);
    *out=LAYER;
    ++t.layers;
    return XR_SUCCESS;
}
static XrResult layer_destroy(XrPassthroughLayerFB layer) {
    assert(layer==LAYER && t.layers && t.pass);
    --t.layers;
    return XR_SUCCESS;
}
static XrResult pass_destroy(XrPassthroughFB pass) {
    assert(pass==PASS && !t.layers && t.pass);
    --t.pass;
    return XR_SUCCESS;
}
XrResult xrGetInstanceProcAddr(XrInstance x,const char *name,PFN_xrVoidFunction *out) {
    assert(x==INSTANCE && !t.window);
    if (!strcmp(name,"xrCreatePassthroughFB")) *out=(PFN_xrVoidFunction)pass_create;
    else if (!strcmp(name,"xrCreatePassthroughLayerFB")) *out=(PFN_xrVoidFunction)layer_create;
    else if (!strcmp(name,"xrDestroyPassthroughFB")) *out=(PFN_xrVoidFunction)pass_destroy;
    else if (!strcmp(name,"xrDestroyPassthroughLayerFB")) *out=(PFN_xrVoidFunction)layer_destroy;
    else return XR_ERROR_FUNCTION_UNSUPPORTED;
    return XR_SUCCESS;
}
XrResult xrBeginSession(XrSession s,const XrSessionBeginInfo *i) {
    assert(s==SESSION && !t.running && i->primaryViewConfigurationType==XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO);
    t.running=true;
    return XR_SUCCESS;
}
XrResult xrEndSession(XrSession s) {
    assert(s==SESSION && t.running && !t.begun);
    t.running=false;
    t.ended=true;
    return XR_SUCCESS;
}
XrResult xrRequestExitSession(XrSession s) {
    assert(s==SESSION && !t.requested && t.running);
    t.requested=true;
    return XR_SUCCESS;
}
XrResult xrPollEvent(XrInstance x,XrEventDataBuffer *event) {
    assert(x==INSTANCE && event->type==XR_TYPE_EVENT_DATA_BUFFER);
    XrEventDataSessionStateChanged *e=(void *)event;
    e->type=XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED;
    e->session=SESSION;
    if (!t.events) { ++t.events; e->state=XR_SESSION_STATE_READY; }
    else if (t.requested) e->state=XR_SESSION_STATE_STOPPING;
    else if (t.events==1 && t.kind!=NO_FOCUS && t.kind!=PUMP_NO_FOCUS) {
        ++t.events;
        e->state=XR_SESSION_STATE_FOCUSED;
    } else if (t.events==2 && t.frame==5 && t.kind==LOST_FOCUS) {
        ++t.events;
        e->state=XR_SESSION_STATE_VISIBLE;
    } else if (t.events==2 && t.frame==5 && t.kind==LOST_PASS) {
        XrEventDataPassthroughStateChangedFB *c=(void *)event;
        c->type=XR_TYPE_EVENT_DATA_PASSTHROUGH_STATE_CHANGED_FB;
        c->flags=XR_PASSTHROUGH_STATE_CHANGED_REINIT_REQUIRED_BIT_FB;
    } else if (t.events==2 && ((t.frame==12 && t.kind==PLAY) || (t.frame==5 && t.window))) {
        ++t.events;
        XrEventDataReferenceSpaceChangePending *c=(void *)event;
        c->type=XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING;
        c->session=SESSION;
        c->changeTime=t.time+(t.window?24000000:1000000);
    } else if (t.window && t.events==3 && t.frame==7) {
        ++t.events;
        e->state=XR_SESSION_STATE_VISIBLE;
    } else if (t.window && t.events==4 && t.frame==8) {
        ++t.events;
        e->state=XR_SESSION_STATE_FOCUSED;
    } else return XR_EVENT_UNAVAILABLE;
    return XR_SUCCESS;
}
XrResult xrWaitFrame(XrSession s,const XrFrameWaitInfo *i,XrFrameState *out) {
    assert(!t.requested); /* This mock immediately queues STOPPING after an exit request. */
    assert(!t.window && s==SESSION && i->type==XR_TYPE_FRAME_WAIT_INFO && !t.waited && !t.begun && t.running);
    t.waited=true;
    t.ms+=(t.kind==NO_FOCUS || t.kind==LOST_POSE)?400:12;
    assert(++t.frame<32);
    out->predictedDisplayTime=t.time=t.ms*1000000+5000;
    out->shouldRender=t.frame!=1;
    return XR_SUCCESS;
}
XrResult xrBeginFrame(XrSession s,const XrFrameBeginInfo *i) {
    assert(s==SESSION && i->type==XR_TYPE_FRAME_BEGIN_INFO && t.waited && !t.begun);
    t.waited=false;
    t.begun=true;
    return t.frame==1?XR_FRAME_DISCARDED:XR_SUCCESS;
}
XrResult xrEndFrame(XrSession s,const XrFrameEndInfo *i) {
    assert(s==SESSION && t.begun && i->displayTime==t.time && i->environmentBlendMode==XR_ENVIRONMENT_BLEND_MODE_OPAQUE);
    t.begun=false;
    ++t.ends;
    if (t.frame==1 || t.requested || (t.kind==RENDER_ERR && t.frame==4)) {
        assert(!i->layerCount);
        return XR_SUCCESS;
    }
    assert(i->layerCount>=1 && i->layers[0]->type==XR_TYPE_COMPOSITION_LAYER_PASSTHROUGH_FB);
    const XrCompositionLayerPassthroughFB *bg=(const void *)i->layers[0];
    assert(bg->layerHandle==LAYER && !bg->space);
    if (t.kind==BAD_FRAME && t.frame==3) return XR_ERROR_RUNTIME_FAILURE;
    if (!t.ready || t.frame==15 || (t.kind==LOST_SYNC && t.frame==6) ||
            (t.kind==LOST_POSE && t.frame>=6)) assert(i->layerCount==1);
    else {
        assert(i->layerCount==3 || i->layerCount==4);
        for (unsigned j=1;j<i->layerCount;j++) {
            const XrCompositionLayerQuad *q=(const void *)i->layers[j];
            assert(q->type==XR_TYPE_COMPOSITION_LAYER_QUAD && q->space==SPACE(3));
            assert(q->eyeVisibility==XR_EYE_VISIBILITY_BOTH && q->layerFlags==XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT);
            assert(q->subImage.swapchain==SWAP(j==1?FOOT:j==2?FRONT:CURSOR));
            assert(NEAR(q->pose.position.x,(t.frame>=13?1:0)+(t.frame==6 && j==3?.215:0)));
            assert(NEAR(q->pose.position.y,j==1?.012:1.5));
            assert(NEAR(q->pose.position.z,j==1?-.32:j==2?-1.25:-1.248));
            assert(NEAR(q->size.width,j==1?.80:j==2?.86:.019));
        }
    }
    return XR_SUCCESS;
}
int64_t preview_clock(void) { return t.ms*1000000; }
bool preview_time(XrInstance x,int64_t *ns,XrTime *xr) {
    assert(t.window && x==INSTANCE);
    *ns=preview_clock();
    *xr=t.time=*ns+7000000;
    return true;
}
void preview_wait(void) {
    assert(t.window);
    if (t.requested) { t.ms+=12; return; }
    assert(t.frame<20);
    if (t.kind==PUMP_NO_FOCUS) { t.ms+=500; return; }
    PreviewSample s;
    int result=preview_read(preview_clock(),PREVIEW_HANDS,&s);
    if (t.frame==2 || t.frame==4 || t.frame==5 || t.frame==7 || t.frame==8)
        assert(result==PREVIEW_MISSING);
    else {
        assert(result==PREVIEW_AVAILABLE && s.ns==preview_clock() && s.head.position.y==.125f && s.floor_y==-1.625);
        assert(s.hands==(t.frame!=1 && t.frame!=3));
        if (s.hands) assert(s.global[1].position.y==1.125f && s.grip[0].position.x==-.25f);
    }
    t.ms+=12;
    if (++t.frame==10) preview_release(t.lease);
}
static void run(enum Test kind,bool ok) {
    memset(&t,0,sizeof(t));
    t.kind=kind;
    t.ms=1000;
    t.window=kind>=PUMP_WINDOW;
    if (t.window) {
        t.lease=preview_acquire();
        PreviewHost host={.instance=INSTANCE,.session=SESSION,.id=t.lease,.local_floor=true};
        assert(preview_loop(&host)==ok);
        assert(!t.begun && !t.ends && !t.ready && !t.pass);
        PreviewSample sample;
        assert(preview_read(preview_clock(),PREVIEW_HANDS,&sample)!=PREVIEW_AVAILABLE);
        if (ok) assert(t.head && t.grips && t.ended);
        preview_release(t.lease);
    } else {
        CalHost host={.instance=INSTANCE,.session=SESSION,.system=SYSTEM,.local_floor=kind!=NO_FLOOR,
            .head_source=calibration_head};
        assert(cal_run(&host)==ok);
        assert(!t.head_active && t.head_resets>0);
        if (kind==PLAY) assert(t.head_resets==2);
        assert(!t.waited && !t.begun && t.frame==t.ends);
        if (ok) assert(t.ready && t.ended && t.requested);
        if (kind==NO_FLOOR || kind==NO_PASS || kind==BAD_FRAME || kind==NO_FOCUS) assert(!t.ready);
        if (kind==LOST_FOCUS || kind==LOST_PASS || kind==LOST_POSE) assert(t.cancel==1);
        if (kind==LOST_SYNC) assert(t.cancel==1 && !t.up && t.down==1 && t.frame==6);
        if (kind==PLAY) assert(t.down==3 && t.up==1 && t.drag==1 && t.cancel==2 && t.hover>=2);
        assert(t.startup_timeout==(kind==NO_FOCUS));
        assert(t.pose_timeout==(kind==LOST_POSE));
    }
    assert(!t.sets && !t.spaces && !t.layers && !t.pass);
    if (kind==STAGE || kind==PUMP_STAGE) assert(t.floor && t.stage);
    if (kind==PLAY || kind==PUMP_WINDOW) assert(t.floor && !t.stage);
}
int main(void) {
    for (int n=PLAY;n<=PUMP_ERROR;n++)
        run(n,n==PLAY || n==STAGE || n==LOST_FOCUS || n==LOST_SYNC || n==PUMP_WINDOW || n==PUMP_STAGE);
    printf("PASS %d synthetic OpenXR sequences: passthrough, floor, Touch, tracking loss, window sampling and cleanup\n",
        PUMP_ERROR+1);
    return 0;
}
