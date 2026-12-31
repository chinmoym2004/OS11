// Joins either forwarder to com.aaditech.os11.packetlab.Forwarder.
#include <jni.h>
#include <stddef.h>

#include "fwd.h"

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

JNIEXPORT jint JNICALL Java_com_aaditech_os11_packetlab_Forwarder_start(
    JNIEnv *env, jobject self, jobject vpn, jint fd, jint mtu, jboolean redirect, jint idle) {
    (void)self;
    (*env)->GetJavaVM(env, &vm);
    if (service) (*env)->DeleteGlobalRef(env, service);
    service = (*env)->NewGlobalRef(env, vpn);
    protect = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, vpn), "protect", "(I)Z");
    if (!service || !protect) return -1;
    return fwd_start(fd, mtu, redirect, idle);
}

JNIEXPORT void JNICALL Java_com_aaditech_os11_packetlab_Forwarder_stop(JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    fwd_stop();
}

JNIEXPORT jlongArray JNICALL Java_com_aaditech_os11_packetlab_Forwarder_stats(JNIEnv *env, jobject self) {
    (void)self;
    long long values[FWD_STAT_COUNT] = {0};
    fwd_stats(values);
    jlong copy[FWD_STAT_COUNT];
    for (int i = 0; i < FWD_STAT_COUNT; i++) copy[i] = values[i];
    jlongArray out = (*env)->NewLongArray(env, FWD_STAT_COUNT);
    if (out) (*env)->SetLongArrayRegion(env, out, 0, FWD_STAT_COUNT, copy);
    return out;
}
