// Include the provider to test snapshots and expiry without Java or a device.
#include "../native/quest_xr.c"
#undef NDEBUG
#include <assert.h>
#include "../native/test_stereo.h"

static DkBody frame_at(uint64_t epoch,int64_t time) {
    DkBody value={.epoch=epoch};
    for (int i=0;i<24;i++) {
        DkJoint *j=&value.joints[i];
        j->role=i;
        j->global=j->local=(DkPose){time,{0,.1*i,0},{0,0,0,1}};
    }
    return value;
}
static void check_live(XrInstance instance,uint64_t epoch) {
    uint8_t ids[]={1,2};
    uint8_t config[48]={0};
    assert(body_set_mode(instance,1)==XR_SUCCESS);
    assert(body_set_parameters(instance,0,config)==XR_SUCCESS);
    body_snapshot(ids,2);
    int64_t time=body_now();
    while (time<=body.lostThrough) time=body_now();
    DkBody first=frame_at(epoch,time);
    body_frame(&first);
    assert(body_live(time,epoch) && !body_live(time-1,epoch) && !body_live(time,epoch+1));
    assert(body_live(time+249999999,epoch) && !body_live(time+250000000,epoch));
    DkJoint joints[24];
    assert(body_pose(instance,0,joints)==XR_SUCCESS && !memcmp(joints,first.joints,sizeof(joints)));
    assert(body_pose(instance,1,joints)==XR_SUCCESS && !body.distinct && body.reads==1);
    body_tracking_lost();
    body_frame(&first);
    assert(!body_live(body_now(),epoch));
    DkBody stale=frame_at(epoch,body.lostThrough);
    body_frame(&stale);
    assert(body_pose(instance,0,joints)==XR_ERROR_TIME_INVALID);
    for (size_t i=0;i<sizeof(joints);i++) assert(!((uint8_t *)joints)[i]);
    while ((time=body_now())<=body.lostThrough) {}
    DkBody newer=frame_at(epoch,time);
    body_frame(&newer);
    body_frame(&first);
    DkBody foreign=frame_at(epoch+1,time);
    body_frame(&foreign);
    assert(body_pose(instance,0,joints)==XR_SUCCESS && !memcmp(joints,newer.joints,sizeof(joints)));
    assert(body.distinct==1 && body.reads==2);
    body_snapshot(ids,1);
    body_snapshot(ids,2);
    body_frame(&newer);
    assert(!body_live(body_now(),epoch));
    while ((time=body_now())<=body.lostThrough) {}
    newer=frame_at(epoch,time);
    body_frame(&newer);
    assert(body_live(time,epoch));
    body.updated=time-2999999999LL;
    assert(body_live(time,epoch) && !body_live(time+1,epoch));
    body_snapshot(ids,2);
    body_frame(&newer);
    assert(!body_live(body_now(),epoch));
    puts("PASS Connect body: exact expiry, delayed replies, distinct reads and reconnect boundaries");
}

static void check_head(void) {
    ConnectHead out;
    assert(!connect_head(1,&out) && out.epoch==0);
    assert(setenv("QPH_XR_TEST_EXTENSIONS","9",1)==0);
    const char *extensions[]={"XR_KHR_android_create_instance","XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate","XR_EXT_hand_tracking","XR_FB_composition_layer_settings",
        "XR_FB_composition_layer_alpha_blend"};
    XrInstanceCreateInfo ci={.type=XR_TYPE_INSTANCE_CREATE_INFO,.next=(void *)1,
        .enabledExtensionCount=6,.enabledExtensionNames=extensions};
    XrInstance instance;
    assert(xrCreateInstance(&ci,&instance)==XR_SUCCESS && ci.enabledExtensionCount==6);
    XrSessionCreateInfo create={.type=XR_TYPE_SESSION_CREATE_INFO,.systemId=2};
    XrSession session;
    assert(xrCreateSession(instance,&create,&session)==XR_SUCCESS);
    void *loader=dlopen("libopenxr_loader.so",RTLD_NOW|RTLD_LOCAL);
    TestStereo *(*fixture)(void)=dlsym(loader,"mock_stereo");
    assert(fixture);
    TestStereo *m=fixture();
    m->enabled=1;
    m->head=(XrSpaceLocation){.type=XR_TYPE_SPACE_LOCATION,.locationFlags=15,
        .pose={.orientation={0,0,0,1},.position={0.1f,1.72f,-0.2f}}};
    XrReferenceSpaceCreateInfo ref={.type=XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW,.poseInReferenceSpace.orientation.w=1};
    XrSpace view,local,stage,floor;
    assert(xrCreateReferenceSpace(session,&ref,&view)==XR_SUCCESS);
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
    assert(xrCreateReferenceSpace(session,&ref,&local)==XR_SUCCESS);
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_STAGE;
    assert(xrCreateReferenceSpace(session,&ref,&stage)==XR_SUCCESS);
    XrSpaceLocation loc={.type=XR_TYPE_SPACE_LOCATION};
    assert(xrLocateSpace(local,stage,100,&loc)==XR_SUCCESS);
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
    ref.poseInReferenceSpace.position.y=-loc.pose.position.y;
    assert(xrCreateReferenceSpace(session,&ref,&floor)==XR_SUCCESS);
    XrEventDataBuffer event={.type=XR_TYPE_EVENT_DATA_BUFFER};
    m->state=XR_SESSION_STATE_VISIBLE;
    assert(xrPollEvent(instance,&event)==XR_SUCCESS);
    int64_t boot=head_ns(CLOCK_BOOTTIME), mono=head_ns(CLOCK_MONOTONIC);
    assert(connect_head(boot-2000000,&out));
    assert(out.epoch>0 && out.bootNs==boot-2000000 && out.orientation[3]==1);
    assert(out.position[0]==(double)m->head.pose.position.x && out.position[1]==(double)m->head.pose.position.y);
    assert(m->headQueryTime==m->conversionTime+5000000000LL);
    assert(llabs(m->conversionTime-(mono-2000000))<2000000);
    uint64_t epoch=out.epoch;
    check_live(instance,epoch);
    assert(!connect_head(boot-100000001,&out) && !out.epoch);
    assert(!connect_head(head_ns(CLOCK_BOOTTIME)+1000000000LL,&out));
    m->head.locationFlags=3;
    assert(!connect_head(head_ns(CLOCK_BOOTTIME)-1000000,&out));
    m->head.locationFlags=15;
    m->head.pose.orientation.w=0;
    assert(!connect_head(head_ns(CLOCK_BOOTTIME)-1000000,&out));
    m->head.pose.orientation.w=1;
    m->state=XR_SESSION_STATE_SYNCHRONIZED;
    assert(xrPollEvent(instance,&event)==XR_SUCCESS);
    assert(!connect_head(head_ns(CLOCK_BOOTTIME)-1000000,&out));
    m->state=XR_SESSION_STATE_FOCUSED;
    assert(xrPollEvent(instance,&event)==XR_SUCCESS);
    assert(connect_head(head_ns(CLOCK_BOOTTIME)-1000000,&out) && out.epoch!=epoch);
    assert(xrDestroySpace(view)==XR_SUCCESS);
    assert(!connect_head(head_ns(CLOCK_BOOTTIME)-1000000,&out));
    m->enabled=0;
    puts("PASS Connect historical head: runtime time conversion, boot/monotonic mapping, tracked flags, focus and epoch invalidation");
}

int main(void) {
    assert(setenv("QPH_XR_TEST_EXTENSIONS","3",1) == 0);
    const char *extensions[] = {"XR_KHR_android_create_instance","XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate"};
    XrInstanceCreateInfo info = { .type = XR_TYPE_INSTANCE_CREATE_INFO, .next = (void *)1,
        .enabledExtensionCount = 3, .enabledExtensionNames = extensions };
    XrInstance instance;
    assert(xrCreateInstance(&info,&instance) == XR_SUCCESS);
    PFN_xrVoidFunction mode, config, connected, calibrated, poses;
    assert(xrGetInstanceProcAddr(instance,"xrSetBodyTrackerModePICO",&mode) == XR_SUCCESS);
    assert(xrGetInstanceProcAddr(instance,"xrSetBodyTrackingAlgParamPICO",&config) == XR_SUCCESS);
    assert(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerConnectStatePICO",&connected) == XR_SUCCESS);
    assert(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerCalibStatePICO",&calibrated) == XR_SUCCESS);
    assert(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerPosePICO",&poses)
           == XR_SUCCESS && poses);
    ConnectBodyLinks links;
    uint8_t parameters[48] = {0}, ids[] = {7,13};
    typedef XrResult (*Mode)(XrInstance,int);
    typedef XrResult (*Config)(XrInstance,int,const void *);
    typedef XrResult (*Connected)(XrInstance,ConnectBodyLinks *);
    typedef XrResult (*Calibrated)(XrInstance,int *);
    assert(((Config)config)(instance,0,parameters) == XR_ERROR_CALL_ORDER_INVALID);
    assert(((Mode)mode)(XR_NULL_HANDLE,1) == XR_ERROR_HANDLE_INVALID);
    assert(((Mode)mode)(instance,2) == XR_ERROR_FEATURE_UNSUPPORTED);
    assert(((Mode)mode)(instance,1) == XR_SUCCESS);
    assert(((Config)config)(instance,0,NULL) == XR_ERROR_VALIDATION_FAILURE);
    assert(((Config)config)(instance,19,parameters) == XR_SUCCESS);
    assert(body.parameter_key == 19 && !memcmp(body.parameters,parameters,48));
    for (unsigned n = 0; n <= 2; ++n) {
        body_snapshot(ids,n);
        assert(((Connected)connected)(instance,&links) == XR_SUCCESS);
        assert(links.count == n && !memcmp(links.ids,ids,n));
        for (unsigned i = n; i < 12; ++i) assert(links.ids[i] == 0);
        int state = 123;
        assert(((Calibrated)calibrated)(instance,&state) == XR_SUCCESS && state == 0);
    }
    body.updated -= 3000000000LL;
    assert(((Connected)connected)(instance,&links) == XR_SUCCESS && !links.count);
    body_snapshot(ids,2);
    body_instance(instance); // A new XR instance needs its own settings.
    assert(((Connected)connected)(instance,&links) == XR_ERROR_CALL_ORDER_INVALID && !links.count);
    assert(((Mode)mode)(instance,1) == XR_SUCCESS);
    assert(((Config)config)(instance,0,parameters) == XR_SUCCESS);
    uint8_t duplicate[] = {7,7};
    body_snapshot(duplicate,2);
    assert(((Connected)connected)(instance,&links) == XR_SUCCESS && !links.count);
    body_snapshot(ids,2);
    body_snapshot(NULL,0);
    assert(((Connected)connected)(instance,&links) == XR_SUCCESS && !links.count);
    body_snapshot(ids,2);
    body_forget(instance);
    assert(((Connected)connected)(instance,&links) == XR_ERROR_HANDLE_INVALID && !links.count);
    puts("PASS Connect private body configuration, real-ID snapshots, uncalibrated state, expiry and teardown");
    check_head();
    return 0;
}
