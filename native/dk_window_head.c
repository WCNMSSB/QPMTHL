/* V1 window calibration. No graphics binding, action sets or frame submission. */
#define _POSIX_C_SOURCE 200809L
#include "swift_android_xr.h"
#include "dk_head.h"

static DkHeadSource head=DK_HEAD_SOURCE_INIT;

typedef struct {
    AndroidXR xr;
    uint64_t lease;
    XrSpace view,floor;
    XrTime valid_after;
    bool running,active;
} WindowHead;

static void log_status(const char *step,XrResult result) {
    __android_log_print(result==XR_SUCCESS?ANDROID_LOG_INFO:ANDROID_LOG_WARN,
            "QPH-Cal","window_head_%s %d",step,result);
}

static bool create_spaces(WindowHead *w) {
    XrReferenceSpaceCreateInfo info={.type=XR_TYPE_REFERENCE_SPACE_CREATE_INFO,
        .referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW,.poseInReferenceSpace.orientation.w=1};
    XrSpace space=XR_NULL_HANDLE;
    XrResult r=xrCreateReferenceSpace(w->xr.session,&info,&space);
    if (r!=XR_SUCCESS) { log_status("view",r); return false; }
    w->view=space;
    if (w->xr.local_floor) {
        info.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT;
        r=xrCreateReferenceSpace(w->xr.session,&info,&space);
        if (r==XR_SUCCESS) { w->floor=space; return true; }
        if (r!=XR_ERROR_REFERENCE_SPACE_UNSUPPORTED) { log_status("floor",r); return false; }
    }
    info.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_STAGE;
    r=xrCreateReferenceSpace(w->xr.session,&info,&space);
    if (r!=XR_SUCCESS) { log_status("stage",r); return false; }
    w->floor=space;
    return true;
}

static bool poll_session(WindowHead *w) {
    for (;;) {
        XrEventDataBuffer event={.type=XR_TYPE_EVENT_DATA_BUFFER};
        XrResult r=xrPollEvent(w->xr.instance,&event);
        if (r==XR_EVENT_UNAVAILABLE) return true;
        if (r!=XR_SUCCESS) { log_status("poll",r); return false; }
        if (event.type==XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING ||
                event.type==XR_TYPE_EVENT_DATA_EVENTS_LOST) return false;
        if (event.type==XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
            const XrEventDataReferenceSpaceChangePending *change=(const void *)&event;
            if (change->session!=w->xr.session) continue;
            if (change->changeTime>w->valid_after) w->valid_after=change->changeTime;
            dk_head_publish(&head,w->lease,w->view,w->floor,w->active,true,w->valid_after);
        }
        if (event.type!=XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) continue;
        const XrEventDataSessionStateChanged *state=(const void *)&event;
        if (state->session!=w->xr.session) continue;
        if (state->state==XR_SESSION_STATE_READY && !w->running) {
            XrSessionBeginInfo begin={.type=XR_TYPE_SESSION_BEGIN_INFO,
                .primaryViewConfigurationType=XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO};
            r=xrBeginSession(w->xr.session,&begin);
            if (r!=XR_SUCCESS) { log_status("begin",r); return false; }
            w->running=true;
        }
        // A headless session can stay synchronized without displaying a layer.
        // Every individual query still requires a tracked 6DoF floor-relative pose.
        bool active=w->running && (state->state==XR_SESSION_STATE_SYNCHRONIZED ||
                state->state==XR_SESSION_STATE_VISIBLE || state->state==XR_SESSION_STATE_FOCUSED);
        dk_head_publish(&head,w->lease,w->view,w->floor,active,w->active && !active,w->valid_after);
        w->active=active;
        if (state->state==XR_SESSION_STATE_STOPPING) {
            if (w->running) xrEndSession(w->xr.session);
            w->running=false;
            return false;
        }
        if (state->state==XR_SESSION_STATE_EXITING || state->state==XR_SESSION_STATE_LOSS_PENDING)
            return false;
    }
}

JNIEXPORT void JNICALL Java_dev_qph_swift_DkWindowHead_runSession(JNIEnv *env,jobject owner,
        jobject activity,jlong lease) {
    if (lease<=0 || !activity) return;
    jclass cls=(*env)->GetObjectClass(env,owner);
    if (!cls) return;
    jmethodID pump=(*env)->GetMethodID(env,cls,"pump","(Z)Z");
    (*env)->DeleteLocalRef(env,cls);
    if (!pump) return;
    WindowHead w={.lease=(uint64_t)lease};
    if (!android_xr_open(env,activity,&w.xr,true)) goto done;
    PFN_xrVoidFunction convert=NULL;
    XrResult r=xrGetInstanceProcAddr(w.xr.instance,"xrConvertTimespecTimeToTimeKHR",&convert);
    if (r!=XR_SUCCESS || !convert) { log_status("time",r); goto done; }
    XrSessionCreateInfo create={.type=XR_TYPE_SESSION_CREATE_INFO,.systemId=w.xr.system};
    for (int retries=0;;retries++) {
        XrSession session=XR_NULL_HANDLE;
        r=xrCreateSession(w.xr.instance,&create,&session);
        if (r==XR_SUCCESS) { w.xr.session=session; break; }
        // Connect may still be releasing its session during the app switch.
        if (r!=XR_ERROR_LIMIT_REACHED || retries==10) { log_status("session",r); goto done; }
        jboolean keep=(*env)->CallBooleanMethod(env,owner,pump,JNI_FALSE);
        if ((*env)->ExceptionCheck(env) || !keep) goto done;
        nanosleep(&(struct timespec){.tv_nsec=100000000},NULL);
    }
    if (!create_spaces(&w) || !dk_head_begin(&head,w.lease,w.xr.instance,(DkHeadConvert)convert,
            xrLocateSpace)) goto done;
    int64_t deadline=xr_millis()+3000;
    log_status("opened",XR_SUCCESS);
    while (poll_session(&w)) {
        jboolean keep=(*env)->CallBooleanMethod(env,owner,pump,w.active);
        if ((*env)->ExceptionCheck(env) || !keep) {
            if (w.running && xrRequestExitSession(w.xr.session)==XR_SUCCESS) {
                int64_t end=xr_millis()+250;
                while (xr_millis()<end && poll_session(&w))
                    nanosleep(&(struct timespec){.tv_nsec=5000000},NULL);
            }
            break;
        }
        if (w.active) deadline=xr_millis()+3000;
        else if (xr_millis()>=deadline) { log_status("timeout",XR_TIMEOUT_EXPIRED); break; }
        nanosleep(&(struct timespec){.tv_nsec=5000000},NULL);
    }
    dk_head_end(&head,w.lease);
done:
    if (w.floor) xrDestroySpace(w.floor);
    if (w.view) xrDestroySpace(w.view);
    android_xr_close(env,&w.xr);
    log_status("closed",XR_SUCCESS);
}

JNIEXPORT jbyteArray JNICALL Java_dev_qph_swift_DkWindowHead_locateHead(JNIEnv *env,jclass cls,
        jlong lease,jlong stamp) {
    (void)cls;
    DkHeadReply reply;
    if (lease<=0 || !dk_head_query(&head,(uint64_t)lease,stamp,&reply)) return NULL;
    jbyteArray result=(*env)->NewByteArray(env,sizeof(reply));
    if (result) (*env)->SetByteArrayRegion(env,result,0,sizeof(reply),(const jbyte *)&reply);
    return result;
}
