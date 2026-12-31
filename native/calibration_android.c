#define _POSIX_C_SOURCE 200809L
#include "swift_android_xr.h"
#include "calibration.h"
#include "dk_head.h"
#include <android/bitmap.h>
#include <EGL/eglext.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    XrSwapchainImageOpenGLESKHR *images;
    uint32_t count;
    uint8_t *rows;
} Texture;

typedef struct {
    AndroidXR xr;
    JNIEnv *env;
    jmethodID stop, ready, pull, recycle, pitch, pointer;
    jfieldID pixels, revision;
    EGLDisplay display;
    EGLContext context;
    EGLSurface pbuffer;
    int64_t format;
    uint64_t lease;
    Texture textures[SURFACE_COUNT];
} AndroidDriver;

static DkHeadSource dk_head=DK_HEAD_SOURCE_INIT;

static void publish_head(CalHost *host,XrSpace view,XrSpace floor,bool active,bool reset,XrTime validAfter) {
    AndroidDriver *driver=host->driver;
    dk_head_publish(&dk_head,driver->lease,view,floor,active,reset,validAfter);
}

void cal_log(const char *event,int value) {
    __android_log_print(value<0 ? ANDROID_LOG_WARN : ANDROID_LOG_INFO,"QPH-Cal","%s %d",event,value);
}
int64_t cal_millis(void) { return xr_millis(); }
void cal_idle(void) { nanosleep(&(struct timespec){.tv_nsec=8000000},NULL); }

static bool checked(JNIEnv *env) {
    if (!(*env)->ExceptionCheck(env)) return true;
    (*env)->ExceptionClear(env);
    cal_log("jni_failed",-1);
    return false;
}
static bool methods(AndroidDriver *d,jobject activity) {
    JNIEnv *env=d->env;
    jclass cls=(*env)->GetObjectClass(env,activity);
    if (!cls) { cal_log("jni_activity_class_failed",-1); return false; }
    jclass frame=NULL;
    bool ok=false;
#define METHOD(field,name,sig) do { d->field=(*env)->GetMethodID(env,cls,name,sig); \
    if (!d->field) { cal_log("jni_method_" name "_failed",-1); goto done; } } while (0)
    METHOD(stop,"shouldStop","()Z");
    METHOD(ready,"ready","()V");
    METHOD(pull,"pull","(I)Ldev/qph/swift/CalibrationViews$Frame;");
    METHOD(recycle,"recycle","(ILandroid/graphics/Bitmap;)V");
    METHOD(pitch,"tracking","(D)V");
    METHOD(pointer,"pointer","(IIFF)V");
#undef METHOD
    frame=(*env)->FindClass(env,"dev/qph/swift/CalibrationViews$Frame");
    if (!frame) { cal_log("jni_frame_class_failed",-1); goto done; }
    d->pixels=(*env)->GetFieldID(env,frame,"pixels","Landroid/graphics/Bitmap;");
    if (!d->pixels) { cal_log("jni_pixels_field_failed",-1); goto done; }
    d->revision=(*env)->GetFieldID(env,frame,"revision","I");
    if (!d->revision) { cal_log("jni_revision_field_failed",-1); goto done; }
    ok=true;
done:
    if (frame) (*env)->DeleteLocalRef(env,frame);
    (*env)->DeleteLocalRef(env,cls);
    return ok;
}

bool cal_cancelled(CalHost *h) {
    AndroidDriver *d=h->driver;
    JNIEnv *e=d->env;
    jboolean stopped=(*e)->CallBooleanMethod(e,d->xr.activity,d->stop);
    return !checked(e) || stopped;
}
bool cal_ready(CalHost *h) {
    AndroidDriver *d=h->driver;
    (*d->env)->CallVoidMethod(d->env,d->xr.activity,d->ready);
    return checked(d->env);
}
bool cal_pitch(CalHost *h,double a) {
    AndroidDriver *d=h->driver;
    (*d->env)->CallVoidMethod(d->env,d->xr.activity,d->pitch,a);
    return checked(d->env);
}
bool cal_pointer(CalHost *h,int serial,int action,float u,float v) {
    AndroidDriver *d=h->driver;
    (*d->env)->CallVoidMethod(d->env,d->xr.activity,d->pointer,serial,action,u,v);
    return checked(d->env);
}

static bool graphics(AndroidDriver *d) {
    PFN_xrGetOpenGLESGraphicsRequirementsKHR query=NULL;
    XrResult result=xrGetInstanceProcAddr(d->xr.instance,"xrGetOpenGLESGraphicsRequirementsKHR",
            (PFN_xrVoidFunction *)&query);
    if (result!=XR_SUCCESS || !query) { cal_log("graphics_proc_failed",result); return false; }
    XrGraphicsRequirementsOpenGLESKHR req={.type=XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
    result=query(d->xr.instance,d->xr.system,&req);
    if (result!=XR_SUCCESS) { cal_log("graphics_requirements_failed",result); return false; }
    d->display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (d->display==EGL_NO_DISPLAY) { cal_log("egl_display_failed",eglGetError()); return false; }
    if (!eglInitialize(d->display,NULL,NULL)) { cal_log("egl_initialize_failed",eglGetError()); return false; }
    if (!eglBindAPI(EGL_OPENGL_ES_API)) { cal_log("egl_bind_failed",eglGetError()); return false; }
    const EGLint attr[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT_KHR,
        EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
    EGLConfig config;
    EGLint count;
    if (!eglChooseConfig(d->display,attr,&config,1,&count) || !count) {
        cal_log("egl_config_failed",eglGetError()); return false;
    }
    const EGLint context_attr[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
    d->context=eglCreateContext(d->display,config,EGL_NO_CONTEXT,context_attr);
    const EGLint surface_attr[]={EGL_WIDTH,16,EGL_HEIGHT,16,EGL_NONE};
    d->pbuffer=eglCreatePbufferSurface(d->display,config,surface_attr);
    if (!d->context || !d->pbuffer || !eglMakeCurrent(d->display,d->pbuffer,d->pbuffer,d->context)) {
        cal_log("egl_context_failed",eglGetError()); return false;
    }
    GLint major=0,minor=0;
    glGetIntegerv(GL_MAJOR_VERSION,&major);
    glGetIntegerv(GL_MINOR_VERSION,&minor);
    XrVersion api=XR_MAKE_VERSION(major,minor,0);
    if (api<req.minApiVersionSupported || api>req.maxApiVersionSupported) {
        cal_log("gles_version_failed",major*100+minor); return false;
    }
    XrGraphicsBindingOpenGLESAndroidKHR binding={.type=XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR,
        .display=d->display,.config=config,.context=d->context};
    XrSessionCreateInfo ci={.type=XR_TYPE_SESSION_CREATE_INFO,.next=&binding,.systemId=d->xr.system};
    XrResult r=XR_ERROR_LIMIT_REACHED;
    for (unsigned attempt=0;attempt<=20;attempt++) {
        r=xrCreateSession(d->xr.instance,&ci,&d->xr.session);
        // The previously focused streaming app may still be releasing its
        // session. V1 waits off the UI thread and only for this specific error.
        if (r!=XR_ERROR_LIMIT_REACHED || !d->lease || attempt==20) break;
        jboolean stopped=(*d->env)->CallBooleanMethod(d->env,d->xr.activity,d->stop);
        if (!checked(d->env) || stopped) return false;
        nanosleep(&(struct timespec){.tv_nsec=100000000},NULL);
    }
    if (r!=XR_SUCCESS) { cal_log("session_failed",r); return false; }
    uint32_t n=0;
    result=xrEnumerateSwapchainFormats(d->xr.session,0,&n,NULL);
    if (result!=XR_SUCCESS || !n) { cal_log("formats_count_failed",result); return false; }
    int64_t *formats=calloc(n,sizeof(*formats));
    if (!formats) { cal_log("formats_allocation_failed",-1); return false; }
    result=xrEnumerateSwapchainFormats(d->xr.session,n,&n,formats);
    if (result==XR_SUCCESS) {
        for (uint32_t i=0;i<n;i++) {
            if (formats[i]==GL_SRGB8_ALPHA8) { d->format=formats[i]; break; }
            if (formats[i]==GL_RGBA8) d->format=formats[i];
        }
    }
    free(formats);
    if (result!=XR_SUCCESS) cal_log("formats_list_failed",result);
    else if (!d->format) cal_log("formats_unsupported",-1);
    return d->format!=0;
}

static void graphics_close(AndroidDriver *d) {
    if (d->display!=EGL_NO_DISPLAY) {
        eglMakeCurrent(d->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if (d->pbuffer) eglDestroySurface(d->display,d->pbuffer);
        if (d->context) eglDestroyContext(d->display,d->context);
        // EGL_DEFAULT_DISPLAY also belongs to Android's hardware-rendered
        // window and video surfaces in this process. Only our objects are owned.
        eglReleaseThread();
    }
    d->display=EGL_NO_DISPLAY;
    d->pbuffer=EGL_NO_SURFACE;
    d->context=EGL_NO_CONTEXT;
}

static void discard(CalHost *h,int slot) {
    AndroidDriver *d=h->driver;
    Texture *t=&d->textures[slot];
    if (h->surface[slot].chain) xrDestroySwapchain(h->surface[slot].chain);
    free(t->images);
    free(t->rows);
    *t=(Texture){0};
    h->surface[slot]=(CalSurface){0};
}
static bool resize(CalHost *h,int slot,int w,int height) {
    AndroidDriver *d=h->driver;
    CalSurface *surface=&h->surface[slot];
    if (surface->chain && w==surface->width && height==surface->height) return true;
    if (w<=0 || height<=0 || w>1280 || height>1280) return false;
    discard(h,slot);
    XrSwapchainCreateInfo info={.type=XR_TYPE_SWAPCHAIN_CREATE_INFO,
        .usageFlags=XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT | XR_SWAPCHAIN_USAGE_SAMPLED_BIT,
        .format=d->format,.sampleCount=1,.width=w,.height=height,.faceCount=1,.arraySize=1,.mipCount=1};
    if (xrCreateSwapchain(h->session,&info,&surface->chain)!=XR_SUCCESS) return false;
    Texture *t=&d->textures[slot];
    if (xrEnumerateSwapchainImages(surface->chain,0,&t->count,NULL)!=XR_SUCCESS || !t->count) return false;
    t->images=calloc(t->count,sizeof(*t->images));
    t->rows=malloc((size_t)w*height*4);
    if (!t->images || !t->rows) return false;
    for (unsigned i=0;i<t->count;i++) t->images[i].type=XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR;
    if (xrEnumerateSwapchainImages(surface->chain,t->count,&t->count,
            (XrSwapchainImageBaseHeader *)t->images)!=XR_SUCCESS) return false;
    surface->width=w;
    surface->height=height;
    return true;
}

static bool upload(CalHost *host,int slot,int revision) {
    AndroidDriver *d=host->driver;
    CalSurface *surface=&host->surface[slot];
    Texture *t=&d->textures[slot];
    uint32_t index;
    XrSwapchainImageAcquireInfo acquire={.type=XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
    XrSwapchainImageWaitInfo wait={.type=XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO,.timeout=50000000};
    XrSwapchainImageReleaseInfo release={.type=XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
    if (xrAcquireSwapchainImage(surface->chain,&acquire,&index)!=XR_SUCCESS || index>=t->count) return false;
    XrResult status=XR_TIMEOUT_EXPIRED;
    for (int i=0;i<10 && status==XR_TIMEOUT_EXPIRED;i++) status=xrWaitSwapchainImage(surface->chain,&wait);
    if (status!=XR_SUCCESS) { cal_log("image_wait",status); return false; }
    glBindTexture(GL_TEXTURE_2D,t->images[index].image);
    glPixelStorei(GL_UNPACK_ALIGNMENT,4);
    glTexSubImage2D(GL_TEXTURE_2D,0,0,0,surface->width,surface->height,GL_RGBA,GL_UNSIGNED_BYTE,t->rows);
    glBindTexture(GL_TEXTURE_2D,0);
    glFlush();
    GLenum error=glGetError();
    if (xrReleaseSwapchainImage(surface->chain,&release)!=XR_SUCCESS || error!=GL_NO_ERROR) return false;
    surface->revision=revision;
    surface->visible=true;
    return true;
}

static bool bitmap(CalHost *host,int slot,jobject image,int serial) {
    AndroidDriver *d=host->driver;
    JNIEnv *e=d->env;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(e,image,&info)!=ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 || !resize(host,slot,info.width,info.height)) return false;
    void *src=NULL;
    if (AndroidBitmap_lockPixels(e,image,&src)!=ANDROID_BITMAP_RESULT_SUCCESS) return false;
    // Software Canvas is premultiplied RGBA. OpenGL's bottom row comes first.
    size_t bytes=(size_t)info.width*4;
    for (unsigned row=0;row<info.height;row++)
        memcpy(d->textures[slot].rows+row*bytes,(uint8_t *)src+(info.height-1-row)*info.stride,bytes);
    if (AndroidBitmap_unlockPixels(e,image)!=ANDROID_BITMAP_RESULT_SUCCESS) return false;
    return upload(host,slot,serial);
}

static bool poll_view(CalHost *host,int slot) {
    AndroidDriver *d=host->driver;
    JNIEnv *e=d->env;
    jobject frame=(*e)->CallObjectMethod(e,d->xr.activity,d->pull,slot);
    if (!checked(e)) return false;
    if (!frame) return true;
    jint serial=(*e)->GetIntField(e,frame,d->revision);
    jobject image=(*e)->GetObjectField(e,frame,d->pixels);
    (*e)->DeleteLocalRef(e,frame);
    if (!checked(e)) return false;
    if (!image) {
        host->surface[slot].visible=false;
        host->surface[slot].revision=serial;
        return true;
    }
    bool ok=bitmap(host,slot,image,serial);
    if (checked(e)) (*e)->CallVoidMethod(e,d->xr.activity,d->recycle,slot,image);
    else ok=false;
    (*e)->DeleteLocalRef(e,image);
    return checked(e) && ok;
}

bool cal_render(CalHost *host) {
    if (!poll_view(host,FRONT) || !poll_view(host,FOOT)) { cal_log("upload_failed",-1); return false; }
    if (!host->surface[CURSOR].visible) {
        if (!resize(host,CURSOR,48,48)) return false;
        AndroidDriver *d=host->driver;
        uint8_t *pixel=d->textures[CURSOR].rows;
        for (int i=0;i<48*48;i++,pixel+=4) {
            float r=hypotf(i%48-23.5f,i/48-23.5f);
            uint8_t alpha=(uint8_t)(255*fminf(1.f,fmaxf(0.f,22.f-r)));
            pixel[0]=pixel[1]=pixel[2]=r<=16 ? alpha : 0;
            pixel[3]=alpha;
        }
        if (!upload(host,CURSOR,1)) return false;
    }
    return true;
}

static jboolean run_session(JNIEnv *env,jobject activity,uint64_t lease) {
    AndroidDriver d={.env=env,.lease=lease};
    cal_log("startup",lease ? 1 : 0);
    bool ok=methods(&d,activity);
    if (ok) {
        cal_log("jni_ready",0);
        ok=lease ? android_xr_open_timed(env,activity,&d.xr) : android_xr_open(env,activity,&d.xr,false);
    }
    if (ok) { cal_log("instance_ready",0); ok=graphics(&d); }
    if (ok) cal_log("graphics_ready",0);
    bool source=false;
    if (ok && lease) {
        PFN_xrVoidFunction convert=NULL;
        ok=xrGetInstanceProcAddr(d.xr.instance,"xrConvertTimespecTimeToTimeKHR",&convert)==XR_SUCCESS &&
            convert && dk_head_begin(&dk_head,lease,d.xr.instance,(DkHeadConvert)convert,xrLocateSpace);
        source=ok;
        cal_log(ok ? "head_source_ready" : "head_source_failed",ok ? 0 : -1);
    }
    CalHost host={.driver=&d,.instance=d.xr.instance,.session=d.xr.session,.system=d.xr.system,
        .local_floor=d.xr.local_floor,.head_source=lease?publish_head:NULL};
    if (ok) ok=cal_run(&host);
    if (source) dk_head_end(&dk_head,lease);
    for (int slot=0;slot<SURFACE_COUNT;slot++) discard(&host,slot);
    android_xr_close(env,&d.xr);
    graphics_close(&d);
    if (!checked(env) || !ok) { cal_log("session_aborted",-1); return JNI_FALSE; }
    cal_log("session_complete",0);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_dev_qph_swift_CalibrationActivity_runSession(JNIEnv *env,jobject activity) {
    return run_session(env,activity,0);
}
JNIEXPORT jboolean JNICALL Java_dev_qph_swift_DkCalibrationActivity_runSession(JNIEnv *env,jobject activity,jlong lease) {
    return lease>0 ? run_session(env,activity,(uint64_t)lease) : JNI_FALSE;
}
JNIEXPORT jbyteArray JNICALL Java_dev_qph_swift_DkCalibrationActivity_locateHead(JNIEnv *env,jclass cls,
                                                                            jlong lease,jlong stamp) {
    (void)cls;
    DkHeadReply reply;
    if (lease<=0 || !dk_head_query(&dk_head,(uint64_t)lease,stamp,&reply)) return NULL;
    jbyteArray result=(*env)->NewByteArray(env,sizeof(reply));
    if (result) (*env)->SetByteArrayRegion(env,result,0,sizeof(reply),(const jbyte *)&reply);
    return result;
}
