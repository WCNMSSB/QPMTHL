#define _POSIX_C_SOURCE 200809L
#include "swift_android_xr.h"
#include <stdlib.h>
#include <string.h>

int64_t xr_millis(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC,&ts);
    return (int64_t)ts.tv_sec*1000+ts.tv_nsec/1000000;
}

static bool extensions(const char *tag,const char **names,uint32_t required,bool *floor) {
    uint32_t count=0;
    XrResult status=xrEnumerateInstanceExtensionProperties(NULL,0,&count,NULL);
    if (status!=XR_SUCCESS || !count) {
        __android_log_print(ANDROID_LOG_WARN,tag,"extensions_count_failed %d",status); return false;
    }
    XrExtensionProperties *props=calloc(count,sizeof(*props));
    if (!props) { __android_log_print(ANDROID_LOG_WARN,tag,"extensions_allocation_failed"); return false; }
    for (uint32_t i=0;i<count;i++) props[i].type=XR_TYPE_EXTENSION_PROPERTIES;
    status=xrEnumerateInstanceExtensionProperties(NULL,count,&count,props);
    bool result=status==XR_SUCCESS;
    if (!result) __android_log_print(ANDROID_LOG_WARN,tag,"extensions_list_failed %d",status);
    for (uint32_t i=0;result && i<=required;i++) {
        bool found=false;
        for (uint32_t j=0;j<count;j++) {
            if (strcmp(names[i],props[j].extensionName)==0) { found=true; break; }
        }
        if (i==required) *floor=found;
        else if (!found) {
            __android_log_print(ANDROID_LOG_WARN,tag,"unsupported %s",names[i]);
            result=false;
        }
    }
    free(props);
    return result;
}

static bool open_xr(JNIEnv *env,jobject activity,AndroidXR *xr,bool headless,bool timed) {
    const char *tag=headless ? "QPH-Preview" : "QPH-Cal";
    JavaVM *vm=NULL;
    if ((*env)->GetJavaVM(env,&vm)!=JNI_OK) {
        __android_log_print(ANDROID_LOG_WARN,tag,"jni_vm_failed"); return false;
    }
    xr->activity=(*env)->NewGlobalRef(env,activity);
    if (!xr->activity) { __android_log_print(ANDROID_LOG_WARN,tag,"jni_activity_ref_failed"); return false; }
    PFN_xrInitializeLoaderKHR init=NULL;
    XrResult lookup=xrGetInstanceProcAddr(XR_NULL_HANDLE,"xrInitializeLoaderKHR",(PFN_xrVoidFunction *)&init);
    if (lookup!=XR_SUCCESS || !init) {
        __android_log_print(ANDROID_LOG_WARN,tag,"loader_proc_failed %d",lookup); return false;
    }
    XrLoaderInitInfoAndroidKHR loader={.type=XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR,
        .applicationVM=vm,.applicationContext=xr->activity};
    XrResult result=init((const XrLoaderInitInfoBaseHeaderKHR *)&loader);
    if (result!=XR_SUCCESS) { __android_log_print(ANDROID_LOG_WARN,tag,"loader_failed %d",result); return false; }
    const char *names[5]={
        XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
        headless ? XR_MND_HEADLESS_EXTENSION_NAME : XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME,
        headless ? XR_KHR_CONVERT_TIMESPEC_TIME_EXTENSION_NAME : XR_FB_PASSTHROUGH_EXTENSION_NAME};
    uint32_t required=3;
    if (!headless && timed) names[required++]=XR_KHR_CONVERT_TIMESPEC_TIME_EXTENSION_NAME;
    names[required]=XR_EXT_LOCAL_FLOOR_EXTENSION_NAME;
    if (!extensions(tag,names,required,&xr->local_floor)) return false;
    XrInstanceCreateInfoAndroidKHR android={.type=XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR,
        .applicationVM=vm,.applicationActivity=xr->activity};
    XrInstanceCreateInfo ci={.type=XR_TYPE_INSTANCE_CREATE_INFO,.next=&android,
        .applicationInfo={.applicationName="PICO Motion Tracker Q3",.applicationVersion=10,
            .engineName="QPH",.engineVersion=10,.apiVersion=XR_MAKE_VERSION(1,0,0)},
        .enabledExtensionCount=required+(xr->local_floor ? 1u : 0u),.enabledExtensionNames=names};
    result=xrCreateInstance(&ci,&xr->instance);
    if (result!=XR_SUCCESS) { __android_log_print(ANDROID_LOG_WARN,tag,"instance_failed %d",result); return false; }
    XrSystemGetInfo system={.type=XR_TYPE_SYSTEM_GET_INFO,.formFactor=XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY};
    result=xrGetSystem(xr->instance,&system,&xr->system);
    if (result!=XR_SUCCESS) __android_log_print(ANDROID_LOG_WARN,tag,"system_failed %d",result);
    return result==XR_SUCCESS;
}

bool android_xr_open(JNIEnv *env,jobject activity,AndroidXR *xr,bool headless) {
    return open_xr(env,activity,xr,headless,false);
}
bool android_xr_open_timed(JNIEnv *env,jobject activity,AndroidXR *xr) {
    return open_xr(env,activity,xr,false,true);
}

void android_xr_close(JNIEnv *env,AndroidXR *xr) {
    if (xr->session) xrDestroySession(xr->session);
    if (xr->instance) xrDestroyInstance(xr->instance);
    if (xr->activity) (*env)->DeleteGlobalRef(env,xr->activity);
    *xr=(AndroidXR){0};
}
