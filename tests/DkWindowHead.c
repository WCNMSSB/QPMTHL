/* Android ARM64 contract test. Only the headless OpenXR calls are provided. */
#define _POSIX_C_SOURCE 200809L
#include <stdint.h>
#include <time.h>
static int64_t test_clock(clockid_t clock) {
    return clock==CLOCK_BOOTTIME?9000000000LL:5000000000LL;
}
#define DK_HEAD_CLOCK test_clock
#include "../native/dk_window_head.c"
#include <assert.h>
#include <stdarg.h>
#include <stdio.h>

#define ACTIVITY ((jobject)1)
#define OWNER ((jobject)2)
#define INSTANCE ((XrInstance)3)
#define SESSION ((XrSession)4)
#define VIEW ((XrSpace)5)
#define FLOOR ((XrSpace)6)
#define LEASE 42
#define TIME 8990000000LL
enum { UNSUPPORTED, REJECTED, NO_FLOOR, WAITING, LOST, RECENTER, STAGE, BUSY, CANCEL };
static int scenario,pumps,began,exits,ended,closed,spaces,ticks,attempts;
static bool ready,synced,reset;
static uint64_t epoch;
static DkHeadReply reply;

int __android_log_print(int priority,const char *tag,const char *format,...) {
    (void)priority; (void)tag; (void)format;
    return 0;
}
int64_t xr_millis(void) { return ++ticks*(scenario==WAITING?1000:10); }
bool android_xr_open(JNIEnv *env,jobject activity,AndroidXR *xr,bool headless) {
    (void)env;
    assert(activity==ACTIVITY && headless);
    if (scenario==UNSUPPORTED) return false;
    xr->instance=INSTANCE;
    xr->system=11;
    xr->local_floor=true;
    return true;
}
void android_xr_close(JNIEnv *env,AndroidXR *xr) {
    (void)env;
    assert(!spaces && !head.lease);
    assert(xr->instance==(scenario==UNSUPPORTED?XR_NULL_HANDLE:INSTANCE));
    assert(xr->session==(scenario<=REJECTED?XR_NULL_HANDLE:SESSION));
    ++closed;
}
static XrResult convert(XrInstance instance,const struct timespec *t,XrTime *out) {
    assert(instance==INSTANCE);
    *out=t->tv_sec*1000000000LL+t->tv_nsec;
    return XR_SUCCESS;
}
XrResult xrGetInstanceProcAddr(XrInstance instance,const char *name,PFN_xrVoidFunction *out) {
    assert(instance==INSTANCE && !strcmp(name,"xrConvertTimespecTimeToTimeKHR"));
    *out=(PFN_xrVoidFunction)convert;
    return XR_SUCCESS;
}
XrResult xrCreateSession(XrInstance instance,const XrSessionCreateInfo *info,XrSession *out) {
    assert(instance==INSTANCE && info->systemId==11 && !info->next && !info->createFlags);
    if (scenario==REJECTED) return XR_ERROR_RUNTIME_FAILURE;
    if (scenario==BUSY && ++attempts==1) return XR_ERROR_LIMIT_REACHED;
    *out=SESSION;
    return XR_SUCCESS;
}
XrResult xrCreateReferenceSpace(XrSession session,const XrReferenceSpaceCreateInfo *info,XrSpace *out) {
    assert(session==SESSION && info->poseInReferenceSpace.orientation.w==1);
    if (!spaces) {
        assert(info->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_VIEW);
        *out=VIEW;
    } else {
        assert(spaces==1);
        if (info->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT) {
            if (scenario==NO_FLOOR || scenario==STAGE) return XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
        } else {
            assert(info->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_STAGE);
            if (scenario==NO_FLOOR) return XR_ERROR_REFERENCE_SPACE_UNSUPPORTED;
            assert(scenario==STAGE);
        }
        *out=FLOOR;
    }
    ++spaces;
    return XR_SUCCESS;
}
XrResult xrDestroySpace(XrSpace space) {
    assert(!head.lease && spaces && space==(spaces==2?FLOOR:VIEW));
    --spaces;
    return XR_SUCCESS;
}
XrResult xrLocateSpace(XrSpace from,XrSpace to,XrTime time,XrSpaceLocation *out) {
    assert(from==VIEW && to==FLOOR && began && !exits && time==4990000000LL);
    out->locationFlags=15;
    out->pose.orientation.w=1;
    out->pose.position.y=1.625f;
    return XR_SUCCESS;
}
XrResult xrBeginSession(XrSession session,const XrSessionBeginInfo *info) {
    assert(session==SESSION && info->primaryViewConfigurationType==XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO);
    ++began;
    return XR_SUCCESS;
}
XrResult xrEndSession(XrSession session) { assert(session==SESSION && exits); ++ended; return XR_SUCCESS; }
XrResult xrRequestExitSession(XrSession session) {
    assert(session==SESSION && began);
    ++exits;
    return XR_SUCCESS;
}
XrResult xrPollEvent(XrInstance instance,XrEventDataBuffer *buffer) {
    assert(instance==INSTANCE && buffer->type==XR_TYPE_EVENT_DATA_BUFFER);
    XrEventDataSessionStateChanged *s=(void *)buffer;
    s->type=XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED;
    s->session=SESSION;
    if (scenario==WAITING) return XR_EVENT_UNAVAILABLE;
    if (!ready) { ready=true; s->state=XR_SESSION_STATE_READY; }
    else if (!synced) { synced=true; s->state=XR_SESSION_STATE_SYNCHRONIZED; }
    else if (exits) s->state=XR_SESSION_STATE_STOPPING;
    else if (pumps && scenario==LOST) s->state=XR_SESSION_STATE_LOSS_PENDING;
    else if (pumps && scenario==RECENTER && !reset) {
        reset=true;
        XrEventDataReferenceSpaceChangePending *e=(void *)buffer;
        e->type=XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING;
        e->session=SESSION;
        e->changeTime=4985000000LL;
    } else return XR_EVENT_UNAVAILABLE;
    return XR_SUCCESS;
}
static jclass get_class(JNIEnv *env,jobject owner) { (void)env; assert(owner==OWNER); return (jclass)7; }
static jmethodID method(JNIEnv *env,jclass cls,const char *name,const char *type) {
    (void)env;
    assert(cls==(jclass)7 && !strcmp(name,"pump") && !strcmp(type,"(Z)Z"));
    return (jmethodID)8;
}
static void delete_ref(JNIEnv *env,jobject ref) { (void)env; assert(ref==(jobject)7); }
static jboolean exception(JNIEnv *env) { (void)env; return JNI_FALSE; }
static jbyteArray bytes(JNIEnv *env,jsize count) {
    (void)env; assert(count==72);
    return (jbyteArray)&reply;
}
static void copy(JNIEnv *env,jbyteArray dest,jsize at,jsize length,const jbyte *data) {
    (void)env;
    assert(dest==(jbyteArray)&reply && !at && length==72);
    memcpy(&reply,data,sizeof(reply));
}
#define QUERY(lease,stamp) Java_dev_qph_swift_DkWindowHead_locateHead(env,NULL,lease,stamp)
static jboolean pump(JNIEnv *env,jobject owner,jmethodID id,...) {
    va_list args;
    va_start(args,id);
    int active=va_arg(args,int);
    va_end(args);
    assert(owner==OWNER && id==(jmethodID)8 && ++pumps<6);
    if (scenario==WAITING || (scenario==BUSY && attempts==1)) {
        assert(!active && !QUERY(LEASE,TIME));
        return JNI_TRUE;
    }
    assert(active && !QUERY(LEASE+1,TIME));
    if (reset) assert(!QUERY(LEASE,TIME-10000000LL));
    assert(QUERY(LEASE,TIME) && reply.epoch && reply.bootNs==TIME && reply.position[1]==1.625);
    if (reset) assert(reply.epoch!=epoch);
    epoch=reply.epoch;
    return pumps==1 && (scenario==RECENTER || scenario==LOST);
}
int main(void) {
    const struct JNINativeInterface table={.GetObjectClass=get_class,.GetMethodID=method,
        .DeleteLocalRef=delete_ref,.ExceptionCheck=exception,.CallBooleanMethod=pump,
        .NewByteArray=bytes,.SetByteArrayRegion=copy};
    JNIEnv callbacks=&table;
    JNIEnv *env=&callbacks;
    for (scenario=UNSUPPORTED;scenario<=CANCEL;scenario++) {
        pumps=began=exits=ended=closed=ticks=0;
        ready=synced=reset=false;
        Java_dev_qph_swift_DkWindowHead_runSession(env,OWNER,ACTIVITY,LEASE);
        assert(closed==1 && !QUERY(LEASE,TIME));
        assert(began==(scenario>=LOST) && ended==(scenario>=RECENTER) && exits==ended);
        if (scenario<WAITING) assert(!pumps);
        if (scenario==RECENTER) assert(reset && pumps==2);
        if (scenario==BUSY) assert(attempts==2 && pumps==2);
        if (scenario==STAGE || scenario==CANCEL || scenario==LOST) assert(pumps==1);
    }
    puts("PASS V1 headless XR refusal, floor selection, startup timeout, loss, recenter, cancellation and release");
    return 0;
}
