// Run the packaged Connect adapter under the arm64 Android linker. Only the
// Java array operations and OpenXR runtime are local test doubles.
#include "openxr/openxr.h"
#include "test_stereo.h"
#include <jni.h>
#include <dlfcn.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "dk_body_wire.h"
#undef NDEBUG
#include <assert.h>

typedef struct { jsize size; jbyte data[sizeof(DkBody)]; } Bytes;
typedef struct { jsize size; jint ids[12]; } Devices;
static Bytes reply;
static jsize length(JNIEnv *env,jarray a) {
    (void)env;
    jsize n;
    memcpy(&n,a,sizeof(n));
    return n;
}
static jbyteArray create(JNIEnv *env,jsize n) {
    (void)env;
    assert(n>0 && (size_t)n<=sizeof(reply.data));
    reply.size=n;
    return (jbyteArray)&reply;
}
static void put(JNIEnv *env,jbyteArray a,jsize start,jsize n,const jbyte *data) {
    assert(!start && n==length(env,a) && a==(jbyteArray)&reply);
    memcpy(reply.data,data,n);
}
static void get(JNIEnv *env,jbyteArray a,jsize start,jsize n,jbyte *data) {
    assert(!start && n==length(env,a) && n>0 && (size_t)n<=sizeof(reply.data));
    memcpy(data,((Bytes *)a)->data,n);
}
static void ids(JNIEnv *env,jintArray a,jsize start,jsize n,jint *data) {
    assert(!start && n==length(env,a) && n>=0 && n<=12);
    memcpy(data,((Devices *)a)->ids,n*sizeof(jint));
}
static jboolean ok(JNIEnv *env) { (void)env; return JNI_FALSE; }
static const struct JNINativeInterface table={
    .GetArrayLength=length,.NewByteArray=create,.GetByteArrayRegion=get,.SetByteArrayRegion=put,
    .GetIntArrayRegion=ids,.ExceptionCheck=ok
};
extern void Java_dev_qph_connect_BodyState_snapshot(JNIEnv *,jclass,jintArray);
extern void Java_dev_qph_connect_BodyState_joints(JNIEnv *,jclass,jbyteArray);
extern jbyteArray Java_dev_qph_connect_BodyState_locateHead(JNIEnv *,jclass,jlong);
extern jbyteArray Java_dev_qph_connect_BodyState_locateMotion(JNIEnv *,jclass,jlong);
static int64_t boot(void) {
    struct timespec t;
    assert(!clock_gettime(CLOCK_BOOTTIME,&t));
    return t.tv_sec*1000000000LL+t.tv_nsec;
}
#define XR(call) assert((call)==XR_SUCCESS)
static XrInstance instance;
static XrSession session;
#include "Server.h"
static TestStereo *runtime;
static void state(XrSessionState value) {
    XrEventDataBuffer event={.type=XR_TYPE_EVENT_DATA_BUFFER};
    runtime->state=value;
    XR(xrPollEvent(instance,&event));
}
static void setup(void) {
    assert(!setenv("QPH_XR_TEST_EXTENSIONS","9",1));
    const char *extensions[]={"XR_KHR_android_create_instance","XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate","XR_EXT_hand_tracking","XR_FB_composition_layer_settings",
        "XR_FB_composition_layer_alpha_blend"};
    XrInstanceCreateInfo ci={.type=XR_TYPE_INSTANCE_CREATE_INFO,.next=(void *)1,
        .enabledExtensionCount=6,.enabledExtensionNames=extensions};
    XR(xrCreateInstance(&ci,&instance));
    XrSessionCreateInfo info={.type=XR_TYPE_SESSION_CREATE_INFO,.systemId=2};
    XR(xrCreateSession(instance,&info,&session));
    void *loader=dlopen("libopenxr_loader.so",RTLD_NOW|RTLD_LOCAL);
    TestStereo *(*stereo)(void)=dlsym(loader,"mock_stereo");
    TestGrip *(*grips)(void)=dlsym(loader,"mock_grip");
    assert(stereo && grips);
    runtime=stereo();
    runtime->enabled=1;
    runtime->head=(XrSpaceLocation){.type=XR_TYPE_SPACE_LOCATION,.locationFlags=15,
        .pose={.orientation={0,0,0,1},.position={0,1.7f,0}}};
    XrReferenceSpaceCreateInfo ref={.type=XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW,.poseInReferenceSpace.orientation.w=1};
    XrSpace view,local,stage,floor;
    XR(xrCreateReferenceSpace(session,&ref,&view));
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
    XR(xrCreateReferenceSpace(session,&ref,&local));
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_STAGE;
    XR(xrCreateReferenceSpace(session,&ref,&stage));
    XrSpaceLocation loc={.type=XR_TYPE_SPACE_LOCATION};
    XR(xrLocateSpace(local,stage,100,&loc));
    ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
    ref.poseInReferenceSpace.position.y=-loc.pose.position.y;
    XR(xrCreateReferenceSpace(session,&ref,&floor));
    TestGrip *g=grips();
    g->active=1;
    XrPath hands[2]={21,22};
    XrActionCreateInfo ai={.type=XR_TYPE_ACTION_CREATE_INFO,.actionName="hand_pose",
        .actionType=XR_ACTION_TYPE_POSE_INPUT,.countSubactionPaths=2,.subactionPaths=hands,
        .localizedActionName="Hand Pose"};
    XrAction action;
    XR(xrCreateAction((XrActionSet)9,&ai,&action));
    XrActionSuggestedBinding bindings[2]={{action,18},{action,16}};
    XrInteractionProfileSuggestedBinding profile={.type=XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING,
        .next=(void *)2,.interactionProfile=1,.suggestedBindings=bindings,.countSuggestedBindings=2};
    XR(xrSuggestInteractionProfileBindings(instance,&profile));
    for (int i=0;i<2;++i) {
        XrActionSpaceCreateInfo space={.type=XR_TYPE_ACTION_SPACE_CREATE_INFO,.action=action,
            .poseInActionSpace.orientation.w=1,.subactionPath=hands[i]};
        XrSpace aim;
        XR(xrCreateActionSpace(session,&space,&aim));
        runtime->hand[i]=runtime->head;
        runtime->hand[i].pose.position=(XrVector3f){i?.3f:-.3f,1.35f,-.22f};
    }
    assert(g->spaces==2 && g->binds==1);
    g->active=0;
    runtime->body=1;
    state(XR_SESSION_STATE_VISIBLE);
}
// Continuous fixture in the mock XR clock. The adapter queries two groups
// of three instants, including 12 and 24 ms of history for acceleration.
static int64_t history_start;
static unsigned positions[3];
static int travel;
static void travel_pose(int part,double seconds,XrSpaceLocation *out) {
    const double pi=3.141592653589793;
    double x=part==0?0:part==1?-.3:.3, y=part?1.35:1.70, z=part?-.22:0;
    if (seconds>=2 && seconds<11) {
        // Integral of the synthetic normal force in Leg.travel.
        double t=fmod(seconds-2,3),h=.15;
        if (t<h) y+=.5*9.81*t*t;
        else if (t<3*h) y+=9.81*(h*h-.5*(t-2*h)*(t-2*h));
        else if (t<4*h) y+=.5*9.81*(4*h-t)*(4*h-t);
    } else if (seconds>=11) {
        double t=fmin(24,seconds-11);
        double ramp=fmin(1,fmin(t,24-t)),gain=.5-.5*cos(pi*ramp);
        double distance=.5*ramp-.5*sin(pi*ramp)/pi;
        double phase=2*pi*t/1.1;
        x+=gain*.035*sin(phase);
        y+=gain*.015*(cos(2*phase)-1);
        z-=.38*(t<1?distance:t>23?23-distance:t-.5);
        if (part) z+=(part==1?1:-1)*gain*.08*sin(phase);
    }
    *out=(XrSpaceLocation){.type=XR_TYPE_SPACE_LOCATION,.locationFlags=15,
        .pose={.orientation={0,0,0,1},.position={x,y,z}}};
}
static void history(int part,XrTime time,XrSpaceLocation *out) {
    ++positions[part];
    double seconds=(time-history_start)*1e-9;
    if (travel) { travel_pose(part,seconds,out); return; }
    double t=seconds<10?0:seconds<15?seconds-10:seconds<20?seconds-15:seconds-20;
    double fade=fmin(1.0,fmax(0.0,2*fmin(t,(seconds<20?5:6)-t)));
    double gain=.5-.5*cos(3.141592653589793*fade);
    double head=seconds<15?0:gain;
    double hand=seconds<10 || (seconds>=15 && seconds<20)?0:gain;
    double yaw=part?0:head*.4*sin(1.4*t);
    double x=.16*head*sin(2*t)+(part==0?0:part==1?-.3:.3);
    double y=part==0?1.7+.13*head*sin(2*t):1.35+hand*(part==1?.15*sin(2*t):.10*sin(3*t));
    double z=.12*head*sin(3*t)-(part?.22:0);
    double pitch=0;
    if (seconds>=27 && seconds<33 && part==0) {
        // Look down and turn in both directions. No upward reach.
        double u=(seconds-27)*3.141592653589793/3, dip=.5-.5*cos(2*u);
        x+=.075*sin(u)*dip;
        y-=.075*dip;
        z-=.06*dip;
        yaw=.43*sin(u)*dip;
        pitch=-.24*dip;
    } else if (seconds>=34 && seconds<40) {
        // Same clock and 1.5 s ramps as Leg.squat, both hands follow.
        double u=fmin(1.5,fmin(seconds-34,40-seconds))*3.141592653589793/1.5;
        double dip=.5-.5*cos(u);
        y-=.25*dip;
        z-=.1*dip;
    }
    double cy=cos(yaw/2),sy=sin(yaw/2),cp=cos(pitch/2),sp=sin(pitch/2);
    *out=(XrSpaceLocation){.type=XR_TYPE_SPACE_LOCATION,.locationFlags=15,
        .pose={.orientation={cy*sp,sy*cp,-sy*sp,cy*cp},.position={x,y,z}}};
}
static void read_all(void *data,size_t n) { assert(fread(data,1,n,stdin)==n); }
static void send_all(const void *data,size_t n) {
    uint32_t size=n;
    assert(fwrite(&size,sizeof(size),1,stdout)==1);
    if (n) assert(fwrite(data,1,n,stdout)==n);
    assert(!fflush(stdout));
}
int main(int argc,char **argv) {
    assert(argc==1 || argc==2);
    if (argc==2) {
        playback=fopen(argv[1],"wbx");
        assert(playback);
    }
    setup();
    PFN_xrVoidFunction mode,config,connected,calibrated,pose;
    XR(xrGetInstanceProcAddr(instance,"xrSetBodyTrackerModePICO",&mode));
    XR(xrGetInstanceProcAddr(instance,"xrSetBodyTrackingAlgParamPICO",&config));
    XR(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerConnectStatePICO",&connected));
    XR(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerCalibStatePICO",&calibrated));
    XR(xrGetInstanceProcAddr(instance,"xrGetBodyTrackerPosePICO",&pose));
    server_setup(session,pose,connected,calibrated,mode,config);
    JNIEnv env=&table;
    for (;;) {
        int cmd=getchar();
        if (cmd==EOF || cmd=='Q') break;
        if (cmd=='C') {
            int prompt=getchar();
            assert(prompt==0 || prompt==1);
            server_prompt(prompt);
            send_all(server.launch,sizeof(server.launch));
        } else if (cmd=='T') {
            int64_t now=boot();
            send_all(&now,8);
        } else if (cmd=='A' || cmd=='W') {
            travel=cmd=='W';
            int64_t start;
            read_all(&start,sizeof(start));
            capture('A',&start,sizeof(start));
            struct timespec ts;
            assert(!clock_gettime(CLOCK_MONOTONIC,&ts));
            history_start=ts.tv_sec*1000000000LL+ts.tv_nsec+5000000000LL+start-boot();
            runtime->history=history;
            send_all(NULL,0);
        } else if (cmd=='B') {
            capture('B',NULL,0);
            runtime->history=NULL;
            assert(positions[0]>0 && positions[0]==positions[1] && positions[1]==positions[2]);
            send_all(positions,sizeof(positions));
        } else if (cmd=='S') {
            XrPosef input[3];
            _Static_assert(sizeof(input)==84,"test head and controllers");
            read_all(input,sizeof(input));
            int flags=getchar();
            assert(flags>=0);
            for (int i=0;i<3;i++) {
                XrSpaceLocation *s=i?&runtime->hand[i-1]:&runtime->head;
                s->pose=input[i];
                s->locationFlags=(flags & (1<<i))?15:3;
            }
            send_all(NULL,0);
        } else if (cmd=='E') {
            state(XR_SESSION_STATE_SYNCHRONIZED);
            state(XR_SESSION_STATE_FOCUSED);
            send_all(NULL,0);
        } else if (cmd=='H' || cmd=='M') {
            int64_t ns;
            read_all(&ns,8);
            jbyteArray result=cmd=='H'?Java_dev_qph_connect_BodyState_locateHead(&env,NULL,ns)
                :Java_dev_qph_connect_BodyState_locateMotion(&env,NULL,ns);
            if (result) assert(result==(jbyteArray)&reply && reply.size==(cmd=='H'?72:536));
            send_all(reply.data,result?reply.size:0);
        } else if (cmd=='I') {
            Devices in={.size=getchar()};
            assert(in.size>=0 && (in.size<=12 || in.size==255));
            if (in.size<=12) read_all(in.ids,sizeof(jint)*in.size);
            Java_dev_qph_connect_BodyState_snapshot(&env,NULL,in.size==255?NULL:(jintArray)&in);
            uint8_t links[13];
            XR(((XrResult (*)(XrInstance,void *))connected)(instance,links));
            assert(links[0]==(in.size==255?0:in.size));
            for (int i=0;i<links[0];i++) assert(links[i+1]==in.ids[i]);
            send_all(links+1,links[0]);
        } else if (cmd=='F') {
            Bytes frame={.size=sizeof(DkBody)};
            int present=getchar();
            assert(present==0 || present==1);
            if (present) read_all(frame.data,frame.size);
            Java_dev_qph_connect_BodyState_joints(&env,NULL,present?(jbyteArray)&frame:NULL);
            send_all(NULL,0);
        } else if (cmd=='P') {
            if (playback) {
                int64_t poll_ns=boot();
                capture('T',&poll_ns,sizeof(poll_ns));
            }
            int value=-1;
            DkBody frame={.epoch=1};
            XR(((XrResult (*)(XrInstance,int *))calibrated)(instance,&value));
            XrResult rc=((XrResult (*)(XrInstance,XrTime,DkJoint *))pose)(instance,boot(),frame.joints);
            server_poll(value,frame.joints);
            if (value) {
                assert(value==1 && rc==XR_SUCCESS && dk_body_valid(&frame));
                capture('F',frame.joints,sizeof(frame.joints));
                send_all(frame.joints,sizeof(frame.joints));
            } else {
                capture('N',NULL,0);
                assert(rc==XR_ERROR_TIME_INVALID);
                for (size_t i=0;i<sizeof(frame.joints);i++) assert(!((uint8_t *)frame.joints)[i]);
                send_all(NULL,0);
            }
        } else abort();
    }
    assert(!server.destroy(server.owner) && !((uint8_t *)server.owner)[0x443]);
    if (playback) {
        uint32_t totals[]={rpc.states,rpc.count};
        capture('Q',totals,sizeof(totals));
        assert(!fclose(playback));
    }
    // The server's process globals expect a real Android Binder service to
    // own them at exit. Like the existing symbol probe, never tear down an
    // unstarted service. Every response above has already been flushed.
    fprintf(stderr,"Connect BodyJointLocationsEvent: %u local protobuf round trips (%zu..%zu bytes)\n",
            rpc.count,rpc.min,rpc.max);
    fprintf(stderr,"Connect UpdateBodyTrackerStateEvent: %u state changes through session queue\n",rpc.states);
    _Exit(0);
}
