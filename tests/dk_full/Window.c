// Test only. Exercise the signed tracker's ordinary-window JNI in a separate
// Android linker process. Its OpenXR calls stop at this local runtime.
#define _POSIX_C_SOURCE 200809L
#include "swift_android_xr.h"
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <string.h>
#include <dlfcn.h>
#undef NDEBUG
#include <assert.h>

#define OWNER ((jobject)1)
#define ACTIVITY ((jobject)2)
#define INSTANCE ((XrInstance)3)
#define SESSION ((XrSession)4)
#define VIEW ((XrSpace)5)
#define FLOOR ((XrSpace)6)
#define VM ((JavaVM *)7)
static bool supported,ready,running,synced,exit_requested,ended,destroyed;
static int spaces,released,located;
static XrPosef pose;
static jlong lease;
static jbyte answer[72];
static jbyteArray (*query)(JNIEnv *,jclass,jlong,jlong);
static void read_all(void *p,size_t n) { assert(fread(p,1,n,stdin)==n); }
static void send_code(int code) { assert(putchar(code)!=EOF && !fflush(stdout)); }

static XrResult init_loader(const XrLoaderInitInfoBaseHeaderKHR *data) {
    const XrLoaderInitInfoAndroidKHR *init=(const void *)data;
    assert(init->type==XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR && init->applicationVM==VM &&
           init->applicationContext==ACTIVITY);
    return XR_SUCCESS;
}
static XrResult convert(XrInstance instance,const struct timespec *t,XrTime *out) {
    assert(instance==INSTANCE);
    *out=t->tv_sec*1000000000LL+t->tv_nsec+2000000000LL;
    return XR_SUCCESS;
}
XrResult xrGetInstanceProcAddr(XrInstance instance,const char *name,PFN_xrVoidFunction *out) {
    if (!instance && !strcmp(name,"xrInitializeLoaderKHR")) *out=(PFN_xrVoidFunction)init_loader;
    else {
        assert(instance==INSTANCE && !strcmp(name,"xrConvertTimespecTimeToTimeKHR"));
        *out=(PFN_xrVoidFunction)convert;
    }
    return XR_SUCCESS;
}
static const char *const names[]={"XR_KHR_android_create_instance","XR_KHR_convert_timespec_time",
                                 "XR_EXT_local_floor","XR_MND_headless"};
XrResult xrEnumerateInstanceExtensionProperties(const char *layer,uint32_t capacity,
        uint32_t *count,XrExtensionProperties *props) {
    assert(!layer);
    *count=supported?4:3;
    if (capacity) {
        assert(capacity>=*count && props);
        for (unsigned k=0;k<*count;k++) {
            assert(props[k].type==XR_TYPE_EXTENSION_PROPERTIES);
            strcpy(props[k].extensionName,names[k]);
            props[k].extensionVersion=1;
        }
    }
    return XR_SUCCESS;
}
XrResult xrCreateInstance(const XrInstanceCreateInfo *info,XrInstance *result) {
    const XrInstanceCreateInfoAndroidKHR *a=info->next;
    assert(supported && a && a->applicationVM==VM && a->applicationActivity==ACTIVITY);
    assert(info->enabledExtensionCount==4);
    for (unsigned k=0;k<4;k++) {
        unsigned found=0;
        for (unsigned i=0;i<4;i++) found+=!strcmp(names[k],info->enabledExtensionNames[i]);
        assert(found==1);
    }
    *result=INSTANCE;
    return XR_SUCCESS;
}
XrResult xrGetSystem(XrInstance instance,const XrSystemGetInfo *info,XrSystemId *id) {
    assert(instance==INSTANCE && info->formFactor==XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY);
    *id=10;
    return XR_SUCCESS;
}
XrResult xrCreateSession(XrInstance instance,const XrSessionCreateInfo *info,XrSession *result) {
    assert(instance==INSTANCE && info->systemId==10 && !info->next);
    *result=SESSION;
    return XR_SUCCESS;
}
XrResult xrCreateReferenceSpace(XrSession session,const XrReferenceSpaceCreateInfo *info,XrSpace *space) {
    assert(session==SESSION && info->poseInReferenceSpace.orientation.w==1);
    if (info->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_VIEW) *space=VIEW;
    else {
        assert(info->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT);
        *space=FLOOR;
    }
    ++spaces;
    return XR_SUCCESS;
}
XrResult xrBeginSession(XrSession session,const XrSessionBeginInfo *begin) {
    assert(session==SESSION && ready && !running &&
           begin->primaryViewConfigurationType==XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO);
    running=true;
    return XR_SUCCESS;
}
XrResult xrPollEvent(XrInstance instance,XrEventDataBuffer *event) {
    assert(instance==INSTANCE && event->type==XR_TYPE_EVENT_DATA_BUFFER);
    XrSessionState s;
    if (exit_requested) s=XR_SESSION_STATE_STOPPING;
    else if (!ready) { s=XR_SESSION_STATE_READY; ready=true; }
    else if (running && !synced) { s=XR_SESSION_STATE_SYNCHRONIZED; synced=true; }
    else return XR_EVENT_UNAVAILABLE;
    *(XrEventDataSessionStateChanged *)event=(XrEventDataSessionStateChanged){
        .type=XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED,.session=SESSION,.state=s};
    return XR_SUCCESS;
}
XrResult xrLocateSpace(XrSpace view,XrSpace floor,XrTime t,XrSpaceLocation *out) {
    assert(view==VIEW && floor==FLOOR && running && synced && t>2000000000LL);
    *out=(XrSpaceLocation){.type=XR_TYPE_SPACE_LOCATION,.locationFlags=15,.pose=pose};
    ++located;
    return XR_SUCCESS;
}
XrResult xrRequestExitSession(XrSession session) {
    assert(session==SESSION && running);
    exit_requested=true;
    return XR_SUCCESS;
}
XrResult xrEndSession(XrSession session) {
    assert(session==SESSION && exit_requested);
    running=false;
    ended=true;
    return XR_SUCCESS;
}
XrResult xrDestroySpace(XrSpace s) {
    assert(s==VIEW || s==FLOOR);
    --spaces;
    return XR_SUCCESS;
}
XrResult xrDestroySession(XrSession s) {
    assert(s==SESSION && ended && !spaces);
    destroyed=true;
    return XR_SUCCESS;
}
XrResult xrDestroyInstance(XrInstance i) {
    assert(i==INSTANCE && destroyed);
    return XR_SUCCESS;
}
static jint get_vm(JNIEnv *e,JavaVM **vm) { (void)e; *vm=VM; return JNI_OK; }
static jobject retain(JNIEnv *e,jobject obj) { (void)e; assert(obj==ACTIVITY); return obj; }
static void release(JNIEnv *e,jobject obj) { (void)e; assert(obj==ACTIVITY); ++released; }
static jclass object(JNIEnv *e,jobject obj) { (void)e; assert(obj==OWNER); return (jclass)8; }
static void drop(JNIEnv *e,jobject obj) { (void)e; assert(obj==(jobject)8); }
static jmethodID lookup(JNIEnv *e,jclass c,const char *n,const char *sig) {
    (void)e;
    assert(c==(jclass)8 && !strcmp(n,"pump") && !strcmp(sig,"(Z)Z"));
    return (jmethodID)9;
}
static jboolean error(JNIEnv *e) { (void)e; return JNI_FALSE; }
static jbyteArray alloc(JNIEnv *e,jsize n) {
    (void)e;
    assert(n==72);
    return (jbyteArray)answer;
}
static void put(JNIEnv *e,jbyteArray arr,jsize at,jsize len,const jbyte *bytes) {
    (void)e;
    assert(arr==(jbyteArray)answer && !at && len==72);
    memcpy(answer,bytes,len);
}
static jboolean pump(JNIEnv *e,jobject obj,jmethodID method,...) {
    assert(obj==OWNER && method==(jmethodID)9);
    va_list ap;
    va_start(ap,method);
    int active=va_arg(ap,int);
    va_end(ap);
    send_code(active?'A':'I');
    for (;;) {
        int code=getchar();
        if (code=='C' || code=='Q') return code=='C';
        if (code==EOF) return JNI_FALSE;
        assert(code=='H' && active);
        int64_t stamp;
        read_all(&stamp,8);
        read_all(&pose,sizeof(pose));
        jbyteArray result=query(e,NULL,lease,stamp);
        if (result) {
            int64_t reply[2];
            memcpy(reply,answer,16);
            assert(result==(jbyteArray)answer && (reply[0]>>62)==1 && reply[1]==stamp);
            assert(putchar(72)!=EOF && fwrite(answer,1,72,stdout)==72 && !fflush(stdout));
        } else send_code(0);
    }
}
static const struct JNINativeInterface jni={
    .GetJavaVM=get_vm,.NewGlobalRef=retain,.DeleteGlobalRef=release,.GetObjectClass=object,
    .DeleteLocalRef=drop,.GetMethodID=lookup,.CallBooleanMethod=pump,.ExceptionCheck=error,
    .NewByteArray=alloc,.SetByteArrayRegion=put
};
int main(int argc,char **argv) {
    assert(argc==3);
    supported=atoi(argv[1])!=0;
    lease=strtoll(argv[2],NULL,10);
    assert(lease>0);
    void *lib=dlopen("libqph_calibration.so",RTLD_NOW|RTLD_LOCAL);
    if (!lib) { fprintf(stderr,"Window fixture: %s\n",dlerror()); return 2; }
    void (*run)(JNIEnv *,jobject,jobject,jlong)=dlsym(lib,"Java_dev_qph_swift_DkWindowHead_runSession");
    query=dlsym(lib,"Java_dev_qph_swift_DkWindowHead_locateHead");
    assert(run && query);
    JNIEnv env=&jni;
    run(&env,OWNER,ACTIVITY,lease);
    assert(released==1 && !spaces && !running && destroyed==supported);
    assert(!query(&env,NULL,lease,1));
    fprintf(stderr,"Tracker window: headless=%d historical locations=%d released=%d\n",
            supported,located,released);
    send_code('Z');
    _Exit(0);
}
