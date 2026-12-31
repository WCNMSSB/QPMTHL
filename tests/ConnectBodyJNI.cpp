// Signed ARM64 adapter and real JNI entry, with a local Java-array fixture.
#include "openxr/openxr.h"
#include <jni.h>
#include <dlfcn.h>
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct Array { jsize size; jint values[13]; };
static jsize length(JNIEnv *,jarray array) { return reinterpret_cast<Array *>(array)->size; }
static void region(JNIEnv *,jintArray array,jsize start,jsize count,jint *out) {
    auto input = reinterpret_cast<Array *>(array);
    assert(start == 0 && count >= 0 && count <= input->size && count <= 12);
    memcpy(out,input->values,count*sizeof(jint));
}
static jboolean exception(JNIEnv *) { return JNI_FALSE; }
struct Links { unsigned char count, ids[12]; };

int main() {
    assert(setenv("QPH_XR_TEST_EXTENSIONS","3",1) == 0);
    void *lib = dlopen("libpico_openxr_loader.so",RTLD_NOW | RTLD_LOCAL);
    assert(lib);
    auto create = reinterpret_cast<PFN_xrCreateInstance>(dlsym(lib,"xrCreateInstance"));
    auto gipa = reinterpret_cast<PFN_xrGetInstanceProcAddr>(dlsym(lib,"xrGetInstanceProcAddr"));
    auto publish = reinterpret_cast<void (*)(JNIEnv *,jclass,jintArray)>(
        dlsym(lib,"Java_dev_qph_connect_BodyState_snapshot"));
    assert(create && gipa && publish);
    const char *extensions[] = {"XR_KHR_android_create_instance","XR_KHR_opengl_es_enable",
        "XR_FB_display_refresh_rate"};
    XrInstanceCreateInfo info{};
    info.type = XR_TYPE_INSTANCE_CREATE_INFO;
    info.next = reinterpret_cast<void *>(1);
    info.enabledExtensionCount = 3;
    info.enabledExtensionNames = extensions;
    XrInstance instance;
    assert(create(&info,&instance) == XR_SUCCESS);
    PFN_xrVoidFunction mode, config, connected, calibrated;
    assert(gipa(instance,"xrSetBodyTrackerModePICO",&mode) == XR_SUCCESS);
    assert(gipa(instance,"xrSetBodyTrackingAlgParamPICO",&config) == XR_SUCCESS);
    assert(gipa(instance,"xrGetBodyTrackerConnectStatePICO",&connected) == XR_SUCCESS);
    assert(gipa(instance,"xrGetBodyTrackerCalibStatePICO",&calibrated) == XR_SUCCESS);
    unsigned char parameters[48]{};
    assert(reinterpret_cast<XrResult (*)(XrInstance,int)>(mode)(instance,1) == XR_SUCCESS);
    assert(reinterpret_cast<XrResult (*)(XrInstance,int,const void *)>(config)(instance,0,parameters) == XR_SUCCESS);
    JNINativeInterface table{};
    table.GetArrayLength = length;
    table.GetIntArrayRegion = region;
    table.ExceptionCheck = exception;
    JNIEnv env{&table};
    const Array inputs[] = {{0,{}},{1,{7}},{2,{7,13}},{2,{7,7}},
        {1,{32}},{1,{257}},{1,{-1}},{13,{}}};
    for (Array input : inputs) {
        publish(&env,nullptr,reinterpret_cast<jintArray>(&input));
        Links links{};
        assert(reinterpret_cast<XrResult (*)(XrInstance,Links *)>(connected)(instance,&links) == XR_SUCCESS);
        bool valid = input.size <= 2 && (input.size == 0 || input.values[0] == 7)
            && (input.size < 2 || input.values[1] == 13);
        assert(links.count == (valid ? input.size : 0));
        for (int i = 0; i < links.count; ++i) assert(links.ids[i] == input.values[i]);
        for (int i = links.count; i < 12; ++i) assert(links.ids[i] == 0);
        int state = 123;
        assert(reinterpret_cast<XrResult (*)(XrInstance,int *)>(calibrated)(instance,&state) == XR_SUCCESS && !state);
    }
    publish(&env,nullptr,nullptr);
    Links links{};
    assert(reinterpret_cast<XrResult (*)(XrInstance,Links *)>(connected)(instance,&links) == XR_SUCCESS && !links.count);
    puts("PASS packaged ARM64 JNI: exact IDs, empty/disconnect, invalid arrays and uncalibrated queries");
}
