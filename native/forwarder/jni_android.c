// Joins a forwarder to the Kotlin object that FWD_CLASS names, with _ for each dot. Call start and
// stop from one thread: nothing here guards them against each other.
#include <jni.h>
#include <stddef.h>
#include <unistd.h>

#include "fwd.h"

#ifndef FWD_CLASS
#define FWD_CLASS com_aaditech_os11shield_Forwarder
#endif
#define JOIN(class, method) Java_##class##_##method
#define NAME(class, method) JOIN(class, method)
#define METHOD(method) NAME(FWD_CLASS, method)

static JavaVM *vm;
static jobject service;
static jmethodID protect;

// Called on forwarder threads before connect(). Without it the VPN would swallow its own traffic.
int fwd_protect(int fd) {
    JNIEnv *env;
    int attached = 0;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) {
        if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return 0;
        attached = 1;
    }
    int ok = (*env)->CallBooleanMethod(env, service, protect, fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        ok = 0;
    }
    if (attached) (*vm)->DetachCurrentThread(vm);
    return ok;
}

static void release(JNIEnv *env) {
    if (service) (*env)->DeleteGlobalRef(env, service);
    service = NULL;
}

JNIEXPORT jint JNICALL METHOD(start)(
    JNIEnv *env, jobject self, jobject vpn, jint fd, jint mtu, jboolean redirect, jint idle) {
    (void)self;
    (*env)->GetJavaVM(env, &vm);
    // A forwarder that runs still needs the reference it has.
    if (service) {
        close(fd);
        return -1;
    }
    protect = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, vpn), "protect", "(I)Z");
    if (protect) service = (*env)->NewGlobalRef(env, vpn);
    if (!service) {
        close(fd);
        return -1;
    }
    if (fwd_start(fd, mtu, redirect, idle) == 0) return 0;
    release(env);
    return -1;
}

JNIEXPORT void JNICALL METHOD(stop)(JNIEnv *env, jobject self) {
    (void)self;
    // After this no thread asks for protection any more.
    fwd_stop();
    release(env);
}

JNIEXPORT jlongArray JNICALL METHOD(stats)(JNIEnv *env, jobject self) {
    (void)self;
    long long values[FWD_STAT_COUNT] = {0};
    fwd_stats(values);
    jlong copy[FWD_STAT_COUNT];
    for (int i = 0; i < FWD_STAT_COUNT; i++) copy[i] = values[i];
    jlongArray out = (*env)->NewLongArray(env, FWD_STAT_COUNT);
    if (out) (*env)->SetLongArrayRegion(env, out, 0, FWD_STAT_COUNT, copy);
    return out;
}
