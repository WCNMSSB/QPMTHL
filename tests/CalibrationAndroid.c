/* Android ARM64 test of the production JNI lookup and EGL cleanup paths.
 * The runtime and hardware display are replaced with local test functions. */
#include "../native/calibration_android.c"
#undef NDEBUG
#include <assert.h>
#include <stdarg.h>
#include <stdio.h>

static int lookup,fail_lookup,local_refs,unbound,surfaces,contexts,released,terminated;
static bool exception,display_live;
static char last_log[160];

int __android_log_print(int priority,const char *tag,const char *format,...) {
    (void)priority; (void)tag;
    va_list args;
    va_start(args,format);
    vsnprintf(last_log,sizeof(last_log),format,args);
    va_end(args);
    return 0;
}
static bool accepts(void) {
    if (++lookup!=fail_lookup) return true;
    exception=true;
    return false;
}
static jclass object_class(JNIEnv *env,jobject activity) {
    (void)env;
    assert(activity==(jobject)(uintptr_t)10);
    if (!accepts()) return NULL;
    ++local_refs;
    return (jclass)(uintptr_t)1;
}
static jmethodID method_id(JNIEnv *env,jclass cls,const char *name,const char *signature) {
    (void)env;
    assert(cls==(jclass)(uintptr_t)1 && name && signature);
    return accepts() ? (jmethodID)(uintptr_t)lookup : NULL;
}
static jclass frame_class(JNIEnv *env,const char *name) {
    (void)env;
    assert(!strcmp(name,"dev/qph/swift/CalibrationViews$Frame"));
    if (!accepts()) return NULL;
    ++local_refs;
    return (jclass)(uintptr_t)2;
}
static jfieldID field_id(JNIEnv *env,jclass cls,const char *name,const char *signature) {
    (void)env;
    assert(cls==(jclass)(uintptr_t)2 && name && signature);
    return accepts() ? (jfieldID)(uintptr_t)lookup : NULL;
}
static void delete_ref(JNIEnv *env,jobject value) {
    (void)env;
    assert(value && local_refs>0);
    --local_refs;
}
static jboolean has_exception(JNIEnv *env) { (void)env; return exception; }
static void clear_exception(JNIEnv *env) { (void)env; assert(exception); exception=false; }

EGLBoolean eglMakeCurrent(EGLDisplay display,EGLSurface draw,EGLSurface read,EGLContext context) {
    assert(display==(EGLDisplay)(uintptr_t)3 && display_live);
    assert(draw==EGL_NO_SURFACE && read==EGL_NO_SURFACE && context==EGL_NO_CONTEXT);
    ++unbound;
    return EGL_TRUE;
}
EGLBoolean eglDestroySurface(EGLDisplay display,EGLSurface surface) {
    assert(display==(EGLDisplay)(uintptr_t)3 && surface==(EGLSurface)(uintptr_t)4 && display_live);
    ++surfaces;
    return EGL_TRUE;
}
EGLBoolean eglDestroyContext(EGLDisplay display,EGLContext context) {
    assert(display==(EGLDisplay)(uintptr_t)3 && context==(EGLContext)(uintptr_t)5 && display_live);
    ++contexts;
    return EGL_TRUE;
}
EGLBoolean eglReleaseThread(void) { ++released; return EGL_TRUE; }
EGLBoolean eglTerminate(EGLDisplay display) {
    (void)display;
    ++terminated;
    display_live=false;
    return EGL_TRUE;
}

int main(void) {
    const struct JNINativeInterface table={.GetObjectClass=object_class,.GetMethodID=method_id,
        .FindClass=frame_class,.GetFieldID=field_id,.DeleteLocalRef=delete_ref,
        .ExceptionCheck=has_exception,.ExceptionClear=clear_exception};
    JNIEnv env=&table;
    const char *failures[]={NULL,"jni_activity_class_failed","jni_method_shouldStop_failed",
        "jni_method_ready_failed","jni_method_pull_failed","jni_method_recycle_failed",
        "jni_method_tracking_failed","jni_method_pointer_failed","jni_frame_class_failed",
        "jni_pixels_field_failed","jni_revision_field_failed"};
    for (int n=0;n<=10;n++) {
        lookup=0; fail_lookup=n; exception=false; last_log[0]=0;
        AndroidDriver driver={.env=&env};
        assert(methods(&driver,(jobject)(uintptr_t)10)==(n==0));
        assert(!local_refs);
        if (n) {
            assert(exception && strstr(last_log,failures[n]));
            assert(!checked(&env) && !exception);
        } else assert(!exception && lookup==10 && driver.stop && driver.pixels && driver.revision);
    }
    for (int n=0;n<4;n++) {
        unbound=surfaces=contexts=released=terminated=0;
        display_live=true;
        AndroidDriver driver={.display=(EGLDisplay)(uintptr_t)3,
            .pbuffer=(n&1)?(EGLSurface)(uintptr_t)4:EGL_NO_SURFACE,
            .context=(n&2)?(EGLContext)(uintptr_t)5:EGL_NO_CONTEXT};
        graphics_close(&driver);
        assert(unbound==1 && surfaces==(n&1) && contexts==!!(n&2) && released==1);
        assert(!terminated && display_live);
        assert(driver.display==EGL_NO_DISPLAY && driver.pbuffer==EGL_NO_SURFACE && driver.context==EGL_NO_CONTEXT);
        graphics_close(&driver);
        assert(unbound==1 && released==1 && !terminated && display_live);
    }
    puts("PASS Android calibration JNI failures and private EGL cleanup preserve shared display");
    return 0;
}
