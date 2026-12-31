// Connect 10.6.6 private ABI. A calibrated event and its data are leased
// together to the same pair, same XR epoch and fresh vendor output.
#include "dk_body_wire.h"
static uint64_t body_epoch(void);
#include <stdint.h>
#include <time.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

typedef struct { uint8_t count, ids[12]; } ConnectBodyLinks;
_Static_assert(sizeof(ConnectBodyLinks) == 13, "Connect byte-ID ABI");
static pthread_mutex_t body_lock = PTHREAD_MUTEX_INITIALIZER;
static struct {
    XrInstance instance;
    int mode, parameter_key;
    bool configured, received;
    uint8_t parameters[48];
    ConnectBodyLinks links;
    int64_t updated, lostThrough;
    int64_t reported, readStamp;
    unsigned reads, distinct;
    DkBody latest;
} body;

static int64_t body_now(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_BOOTTIME, &ts)) return -1;
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

// A worker or Binder reply can arrive after a tracking or link loss. Drop
// data captured before that boundary even when the XR space did not change.
// Never acquire the stereo/grip locks while holding body_lock.
static void body_drop_locked(int64_t now) {
    body.latest.epoch=0;
    if (now>body.lostThrough) body.lostThrough=now;
}

static void body_tracking_lost(void) {
    pthread_mutex_lock(&body_lock);
    body_drop_locked(body_now());
    pthread_mutex_unlock(&body_lock);
}

static void body_instance(XrInstance instance) {
    pthread_mutex_lock(&body_lock);
    // The authenticated binding can arrive before instance creation.
    body.instance = instance;
    body_drop_locked(body_now());
    body.reported=body.readStamp=0;
    body.reads=body.distinct=0;
    body.mode = 0;
    body.configured = false;
    body.parameter_key = 0;
    memset(body.parameters, 0, sizeof(body.parameters));
    pthread_mutex_unlock(&body_lock);
}

static void body_forget(XrInstance instance) {
    pthread_mutex_lock(&body_lock);
    if (body.instance == instance) memset(&body, 0, sizeof(body));
    pthread_mutex_unlock(&body_lock);
}

static void __attribute__((unused)) body_snapshot(const uint8_t *ids, unsigned count) {
    ConnectBodyLinks links = {0};
    bool valid = ids && count <= 12;
    unsigned previous = 0;
    for (unsigned i = 0; valid && i < count; ++i) {
        valid = ids[i] > previous && ids[i] <= 31;
        previous = ids[i];
    }
    if (valid) {
        links.count = (uint8_t)count;
        if (count) memcpy(links.ids, ids, count);
    }
    pthread_mutex_lock(&body_lock);
    int64_t now = body_now();
    if (!valid || links.count!=2 || memcmp(&links,&body.links,sizeof(links)) ||
            now<body.updated || now-body.updated>=3000000000LL) body_drop_locked(now);
    body.links = links;
    body.received = valid && now >= 0;
    body.updated = now;
    pthread_mutex_unlock(&body_lock);
}

static XrResult body_set_mode(XrInstance instance, int mode) {
    pthread_mutex_lock(&body_lock);
    XrResult rc = !instance || instance != body.instance ? XR_ERROR_HANDLE_INVALID
        : (mode != 1 ? XR_ERROR_FEATURE_UNSUPPORTED : XR_SUCCESS);
    if (rc == XR_SUCCESS) body.mode = mode;
    pthread_mutex_unlock(&body_lock);
    return rc;
}

static XrResult body_set_parameters(XrInstance instance, int key, const void *parameters) {
    // Keep the 48-byte setting for this instance. The DK uses its own fit model.
    pthread_mutex_lock(&body_lock);
    XrResult rc = !instance || instance != body.instance ? XR_ERROR_HANDLE_INVALID
        : (!parameters ? XR_ERROR_VALIDATION_FAILURE
        : (body.mode != 1 ? XR_ERROR_CALL_ORDER_INVALID : XR_SUCCESS));
    if (rc == XR_SUCCESS) {
        body.parameter_key = key;
        memcpy(body.parameters, parameters, sizeof(body.parameters));
        body.configured = true;
    }
    pthread_mutex_unlock(&body_lock);
    return rc;
}

static XrResult body_connected(XrInstance instance, ConnectBodyLinks *links) {
    if (!links) return XR_ERROR_VALIDATION_FAILURE;
    memset(links, 0, sizeof(*links));
    int64_t now = body_now();
    pthread_mutex_lock(&body_lock);
    XrResult rc = !instance || instance != body.instance ? XR_ERROR_HANDLE_INVALID
        : (!body.configured ? XR_ERROR_CALL_ORDER_INVALID : XR_SUCCESS);
    if (rc == XR_SUCCESS && body.received && now >= body.updated
            && now - body.updated < 3000000000LL) *links = body.links;
    pthread_mutex_unlock(&body_lock);
    return rc;
}

static bool body_live(int64_t now,uint64_t epoch) {
    int64_t stamp=body.latest.joints[0].local.hostNs;
    return body.received && body.links.count==2 && now>=body.updated && now-body.updated<3000000000LL &&
        epoch && body.latest.epoch==epoch && stamp>body.lostThrough && now>=stamp && now-stamp<250000000LL;
}
static void __attribute__((unused)) body_frame(const DkBody *frame) {
    if (!dk_body_valid(frame)) { body_tracking_lost(); return; }
    uint64_t epoch=body_epoch();
    int64_t stamp=frame->joints[0].local.hostNs;
    pthread_mutex_lock(&body_lock);
    int64_t now=body_now();
    if (epoch && epoch==frame->epoch && body.received && body.links.count==2 &&
            now>=body.updated && now-body.updated<3000000000LL &&
            stamp>body.lostThrough && now>=stamp && now-stamp<250000000LL &&
            (body.latest.epoch!=epoch || stamp>body.latest.joints[0].local.hostNs)) body.latest=*frame;
    pthread_mutex_unlock(&body_lock);
}
static XrResult body_calibrated(XrInstance instance, int *calibrated) {
    if (!calibrated) return XR_ERROR_VALIDATION_FAILURE;
    uint64_t epoch=body_epoch();
    pthread_mutex_lock(&body_lock);
    XrResult rc = !instance || instance != body.instance ? XR_ERROR_HANDLE_INVALID
        : (!body.configured ? XR_ERROR_CALL_ORDER_INVALID : XR_SUCCESS);
    *calibrated=rc==XR_SUCCESS && body_live(body_now(),epoch);
    pthread_mutex_unlock(&body_lock);
    return rc;
}
static XrResult body_pose(XrInstance instance,XrTime prediction,DkJoint *joints) {
    if (!joints) return XR_ERROR_VALIDATION_FAILURE;
    memset(joints,0,sizeof(body.latest.joints));
    // The server requests the current frame at its own display time. Keep
    // sensor timestamps intact and never extrapolate to the predicted time.
    uint64_t epoch=body_epoch();
    pthread_mutex_lock(&body_lock);
    int64_t now=body_now();
    unsigned reads=0, distinct=0;
    XrResult rc=!instance || instance!=body.instance ? XR_ERROR_HANDLE_INVALID :
        !body.configured ? XR_ERROR_CALL_ORDER_INVALID :
        prediction<0 || !body_live(now,epoch) ? XR_ERROR_TIME_INVALID : XR_SUCCESS;
    if (rc==XR_SUCCESS) {
        memcpy(joints,body.latest.joints,sizeof(body.latest.joints));
        // Log only successful aggregate reads of the actual private XR API.
        // Several display polls can read the same vendor sample.
        ++body.reads;
        if (body.readStamp!=joints[0].local.hostNs) ++body.distinct;
        body.readStamp=joints[0].local.hostNs;
        if (!body.reported || now-body.reported>=5000000000LL) {
            reads=body.reads;
            distinct=body.distinct;
            body.reported=now;
            body.reads=body.distinct=0;
        }
    }
    pthread_mutex_unlock(&body_lock);
    if (reads) LOG("DK body reads=%u distinct=%u",reads,distinct);
    return rc;
}

static bool body_proc(const char *name, PFN_xrVoidFunction *fn) {
    struct { const char *name; PFN_xrVoidFunction fn; } const functions[] = {
        { "xrSetBodyTrackerModePICO", (PFN_xrVoidFunction)body_set_mode },
        { "xrSetBodyTrackingAlgParamPICO", (PFN_xrVoidFunction)body_set_parameters },
        { "xrGetBodyTrackerConnectStatePICO", (PFN_xrVoidFunction)body_connected },
        { "xrGetBodyTrackerPosePICO", (PFN_xrVoidFunction)body_pose },
        { "xrGetBodyTrackerCalibStatePICO", (PFN_xrVoidFunction)body_calibrated }
    };
    for (unsigned i = 0; i < sizeof(functions)/sizeof(functions[0]); ++i) {
        if (!strcmp(name, functions[i].name)) { *fn = functions[i].fn; return true; }
    }
    return false;
}

#ifdef __ANDROID__
JNIEXPORT void JNICALL Java_dev_qph_connect_BodyState_joints(JNIEnv *env,jclass cls,jbyteArray input) {
    (void)cls;
    DkBody frame;
    if (!input || (*env)->GetArrayLength(env,input)!=(jsize)sizeof(frame)) { body_frame(NULL); return; }
    (*env)->GetByteArrayRegion(env,input,0,sizeof(frame),(jbyte *)&frame);
    body_frame((*env)->ExceptionCheck(env)?NULL:&frame);
}
JNIEXPORT void JNICALL Java_dev_qph_connect_BodyState_snapshot(JNIEnv *env, jclass cls, jintArray input) {
    (void)cls;
    uint8_t ids[12] = {0};
    if (!input) { body_snapshot(NULL, 0); return; }
    jsize count = (*env)->GetArrayLength(env, input);
    if (count > 12) { body_snapshot(NULL, 0); return; }
    jint values[12];
    (*env)->GetIntArrayRegion(env, input, 0, count, values);
    if ((*env)->ExceptionCheck(env)) return;
    for (jsize i = 0; i < count; ++i) {
        if (values[i] < 1 || values[i] > 31) { body_snapshot(NULL, 0); return; }
        ids[i] = (uint8_t)values[i];
    }
    body_snapshot(ids, (unsigned)count);
}
#endif
