#define _POSIX_C_SOURCE 200809L
#include "swift_android_xr.h"
#include "preview_xr.h"
#include <dlfcn.h>
#include <pthread.h>

/* P/Invoke resolves the remaining functions through the unmodified libtracking.so
 * dependency. These three also defer to the stock implementation outside the V2
 * preview. Do not provide body, calibration, count, height or pairing overrides. */
#define EXPORT __attribute__((visibility("default")))
static int (*original_head)(SwiftSixDof *);
static int (*original_hands)(SwiftController *,SwiftController *,SwiftController *,SwiftController *);
static double (*original_floor)(void);
static pthread_once_t original_once=PTHREAD_ONCE_INIT;
static void originals(void) {
    void *lib=dlopen("libtracking.so",RTLD_LOCAL|RTLD_NOW);
    if (lib) {
        original_head=dlsym(lib,"PT_GetHeadTrackingData");
        original_hands=dlsym(lib,"PT_GetControllerData");
        original_floor=dlsym(lib,"getFloorHeightProp");
    }
}
void preview_log(const char *label,int result) {
    __android_log_print(result<0 ? ANDROID_LOG_WARN : ANDROID_LOG_INFO,"QPH-Preview","%s %d",label,result);
}
int64_t preview_clock(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC,&now);
    return (int64_t)now.tv_sec*1000000000LL+now.tv_nsec;
}
void preview_wait(void) { nanosleep(&(struct timespec){.tv_nsec=12500000},NULL); }

static PFN_xrConvertTimespecTimeToTimeKHR convert_time; /* single owner on SwiftPreviewXR */
bool preview_time(XrInstance instance,int64_t *ns,XrTime *xr) {
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC,&now)!=0 || convert_time(instance,&now,xr)!=XR_SUCCESS) return false;
    *ns=(int64_t)now.tv_sec*1000000000LL+now.tv_nsec;
    return true;
}
EXPORT int PT_GetHeadTrackingData(SwiftSixDof *out) {
    if (!out) return -1;
    PreviewSample sample;
    int state=preview_read(preview_clock(),PREVIEW_HEAD,&sample);
    if (state!=PREVIEW_IDLE) {
        int result=preview_head(&sample,out);
        if (!result && sample.first_read) preview_log("head_read",0);
        return result;
    }
    pthread_once(&original_once,originals);
    return original_head ? original_head(out) : -1;
}
EXPORT int PT_GetControllerData(SwiftController *gl,SwiftController *gr,SwiftController *l,SwiftController *r) {
    if (!gl || !gr || !l || !r) return -1;
    PreviewSample sample;
    int state=preview_read(preview_clock(),PREVIEW_HANDS,&sample);
    if (state!=PREVIEW_IDLE) {
        int result=preview_hands(&sample,gl,gr,l,r);
        if (!result && sample.first_read) preview_log("grips_read",0);
        return result;
    }
    pthread_once(&original_once,originals);
    return original_hands ? original_hands(gl,gr,l,r) : -1;
}
EXPORT double getFloorHeightProp(void) {
    PreviewSample sample;
    if (preview_read(preview_clock(),PREVIEW_FLOOR,&sample)==PREVIEW_AVAILABLE) {
        if (sample.first_read) preview_log("floor_read",0);
        return sample.floor_y;
    }
    pthread_once(&original_once,originals);
    return original_floor ? original_floor() : 0;
}
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm,void *reserved) {
    (void)vm; (void)reserved;
    return JNI_VERSION_1_6;
}
JNIEXPORT jlong JNICALL Java_dev_qph_swift_PreviewSession_acquire(JNIEnv *env,jclass cls) {
    (void)env; (void)cls;
    return preview_acquire();
}
JNIEXPORT jlong JNICALL Java_dev_qph_swift_PreviewSession_peekFloor(JNIEnv *env,jclass cls,jlong id,jfloatArray out) {
    (void)cls;
    if (!out || (*env)->GetArrayLength(env,out)<1) return 0;
    float height;
    uint64_t generation=preview_peek_floor(id,preview_clock(),&height);
    (*env)->SetFloatArrayRegion(env,out,0,1,&height);
    return (jlong)generation;
}
JNIEXPORT void JNICALL Java_dev_qph_swift_PreviewSession_release(JNIEnv *env,jclass cls,jlong id) {
    (void)env; (void)cls;
    preview_release(id);
}
JNIEXPORT void JNICALL Java_dev_qph_swift_PreviewSession_sample(JNIEnv *env,jclass cls,jobject activity,jlong id) {
    (void)cls;
    if (!preview_live(id)) return;
    AndroidXR xr={0};
    if (!android_xr_open(env,activity,&xr,true)) goto done;
    convert_time=NULL;
    if (xrGetInstanceProcAddr(xr.instance,"xrConvertTimespecTimeToTimeKHR",
        (PFN_xrVoidFunction *)&convert_time)!=XR_SUCCESS || !convert_time) goto done;
    // No graphics binding and no visible VR Activity. Do not try this without
    // XR_MND_headless or silently switch a 2D preview into immersive mode.
    XrSessionCreateInfo create={.type=XR_TYPE_SESSION_CREATE_INFO,.systemId=xr.system};
    XrResult r=XR_ERROR_LIMIT_REACHED;
    for (int i=0;i<20 && preview_live(id);i++) {
        r=xrCreateSession(xr.instance,&create,&xr.session);
        if (r!=XR_ERROR_LIMIT_REACHED) break; /* VST may still be shutting down. */
        nanosleep(&(struct timespec){.tv_nsec=100000000},NULL);
    }
    if (r!=XR_SUCCESS) { preview_log("session_failed",r); goto done; }
    preview_log("headless",0);
    PreviewHost host={.instance=xr.instance,.session=xr.session,.id=id,.local_floor=xr.local_floor};
    if (!preview_loop(&host)) preview_log("sampling_failed",-1);
done:
    preview_release(id);
    android_xr_close(env,&xr);
    preview_log("closed",0);
}
