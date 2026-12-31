// The Linux JVM cannot load Android ELF directly. Forward the unmodified
// Java native entry points to the two independent Android linker fixtures.
#include <jni.h>
#define CONNECT "dev/qph/connect/BodyFixture"
#define WINDOW "dev/qph/swift/WindowFixture"
static jmethodID method(JNIEnv *env,jclass owner,const char *name,const char *sig) {
    return owner?(*env)->GetStaticMethodID(env,owner,name,sig):NULL;
}
JNIEXPORT void JNICALL Java_dev_qph_connect_BodyState_snapshot(JNIEnv *env,jclass cls,jintArray ids) {
    (void)cls;
    jclass target=(*env)->FindClass(env,CONNECT);
    jmethodID fn=method(env,target,"publish","([I)V");
    if (fn) (*env)->CallStaticVoidMethod(env,target,fn,ids);
}
JNIEXPORT void JNICALL Java_dev_qph_connect_BodyState_joints(JNIEnv *env,jclass cls,jbyteArray frame) {
    (void)cls;
    jclass target=(*env)->FindClass(env,CONNECT);
    jmethodID fn=method(env,target,"frame","([B)V");
    if (fn) (*env)->CallStaticVoidMethod(env,target,fn,frame);
}
static jbyteArray request(JNIEnv *env,const char *name,jlong stamp) {
    jclass target=(*env)->FindClass(env,CONNECT);
    jmethodID fn=method(env,target,name,"(J)[B");
    return fn?(*env)->CallStaticObjectMethod(env,target,fn,stamp):NULL;
}
JNIEXPORT jbyteArray JNICALL Java_dev_qph_connect_BodyState_locateHead(JNIEnv *env,jclass cls,jlong stamp) {
    (void)cls;
    return request(env,"head",stamp);
}
JNIEXPORT jbyteArray JNICALL Java_dev_qph_connect_BodyState_locateMotion(JNIEnv *env,jclass cls,jlong stamp) {
    (void)cls;
    return request(env,"motion",stamp);
}
JNIEXPORT jbyteArray JNICALL Java_dev_qph_swift_DkWindowHead_locateHead(JNIEnv *env,jclass cls,jlong lease,jlong stamp) {
    (void)cls;
    jclass target=(*env)->FindClass(env,WINDOW);
    jmethodID fn=method(env,target,"locate","(JJ)[B");
    return fn?(*env)->CallStaticObjectMethod(env,target,fn,lease,stamp):NULL;
}
JNIEXPORT void JNICALL Java_dev_qph_swift_DkWindowHead_runSession(JNIEnv *env,jobject obj,jobject activity,jlong lease) {
    if (!activity) return;
    jclass owner=(*env)->GetObjectClass(env,obj);
    if (!owner) return;
    jmethodID pump=(*env)->GetMethodID(env,owner,"pump","(Z)Z");
    if (!pump) return;
    jclass target=(*env)->FindClass(env,WINDOW);
    jmethodID step=method(env,target,"pump","(IJ)I");
    if (!step) return;
    jint state=2;
    for (;;) {
        jint reply=(*env)->CallStaticIntMethod(env,target,step,state,lease);
        if ((*env)->ExceptionCheck(env) || reply<0) return;
        state=(*env)->CallBooleanMethod(env,obj,pump,reply!=0);
        if ((*env)->ExceptionCheck(env)) return;
    }
}
