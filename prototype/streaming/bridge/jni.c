#include <jni.h>
#include <string.h>
#include "bridge.h"

#define BRIDGE(name) Java_org_thaibridge_dev_streaming_StreamingCapture_##name
#define HANDLE(value) ((TBCapture *)(intptr_t)(value))

JNIEXPORT jlong JNICALL BRIDGE(openNative)(JNIEnv *env, jobject owner, jbyteArray path,
                                         jlong start, jint capacity, jboolean quiet,
                                         jint lookaheadMs) {
    (void)owner;
    const jsize size = (*env)->GetArrayLength(env, path);
    if (size <= 0 || size > 4096 || start < 0 || capacity <= 0 || lookaheadMs < 0) return 0;
    char utf8[4097];
    (*env)->GetByteArrayRegion(env, path, 0, size, (jbyte *)utf8);
    if ((*env)->ExceptionCheck(env) || memchr(utf8, 0, (size_t)size)) return 0;
    utf8[size] = 0;
    return (jlong)(intptr_t)tb_capture_open_mode(utf8, (uint64_t)start, (uint32_t)capacity,
                                                 quiet != 0, (uint32_t)lookaheadMs);
}

JNIEXPORT jint JNICALL BRIDGE(offerNative)(JNIEnv *env, jobject owner, jlong handle,
                                          jlong start, jshortArray pcm) {
    (void)owner;
    if (start < 0 || (*env)->GetArrayLength(env, pcm) != 320) return TB_INVALID;
    int16_t samples[320];
    (*env)->GetShortArrayRegion(env, pcm, 0, 320, samples);
    if ((*env)->ExceptionCheck(env)) return TB_INVALID;
    return tb_capture_offer(HANDLE(handle), (uint64_t)start, samples, 320);
}

JNIEXPORT jint JNICALL BRIDGE(fenceNative)(JNIEnv *env, jobject owner, jlong handle,
                                          jboolean reset, jlong sample) {
    (void)env;
    (void)owner;
    if (sample < 0) return TB_INVALID;
    return tb_capture_fence(HANDLE(handle), reset != 0, (uint64_t)sample);
}

JNIEXPORT jint JNICALL BRIDGE(ingestNative)(JNIEnv *env, jobject owner, jlong handle,
                                            jlong start, jshortArray pcm, jint count) {
    (void)owner;
    if (start < 0 || count <= 0 || count > 320 || count > (*env)->GetArrayLength(env, pcm)) return TB_INVALID;
    int16_t samples[320];
    (*env)->GetShortArrayRegion(env, pcm, 0, count, samples);
    if ((*env)->ExceptionCheck(env)) return TB_INVALID;
    return tb_capture_ingest(HANDLE(handle), (uint64_t)start, samples, (uint32_t)count);
}

JNIEXPORT jint JNICALL BRIDGE(finishInputNative)(JNIEnv *env, jobject owner, jlong handle) {
    (void)env;
    (void)owner;
    return tb_capture_finish_input(HANDLE(handle));
}

JNIEXPORT jint JNICALL BRIDGE(stopNative)(JNIEnv *env, jobject owner, jlong handle,
                                         jlong end, jshortArray pcm) {
    (void)owner;
    const jsize size = (*env)->GetArrayLength(env, pcm);
    if (end < 0 || size >= 320) return TB_INVALID;
    int16_t samples[320];
    if (size) (*env)->GetShortArrayRegion(env, pcm, 0, size, samples);
    if ((*env)->ExceptionCheck(env)) return TB_INVALID;
    return tb_capture_stop(HANDLE(handle), (uint64_t)end, samples, (uint32_t)size);
}

JNIEXPORT jbyteArray JNICALL BRIDGE(pollNative)(JNIEnv *env, jobject owner, jlong handle) {
    (void)owner;
    char *json = tb_capture_poll(HANDLE(handle));
    if (!json) return NULL;
    const jsize len = (jsize)strlen(json);
    jbyteArray result = (*env)->NewByteArray(env, len);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, len, (const jbyte *)json);
    tb_capture_free(json);
    return result;
}

JNIEXPORT void JNICALL BRIDGE(closeNative)(JNIEnv *env, jobject owner, jlong handle) {
    (void)env;
    (void)owner;
    tb_capture_close(HANDLE(handle));
}
