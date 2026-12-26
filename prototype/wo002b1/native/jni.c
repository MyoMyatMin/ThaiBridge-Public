#include <jni.h>
#include <stdint.h>
#include <string.h>

typedef struct EdgeModel EdgeModel;
EdgeModel *tb_open(const char *path);
void tb_close(EdgeModel *model);
char *tb_wav(const EdgeModel *model, const char *path);
char *tb_pcm(const EdgeModel *model, const int16_t *pcm, size_t len);
void tb_free(char *text);

static jbyteArray utf8(JNIEnv *env, char *text) {
    if (!text) return NULL;
    jsize length = (jsize)strlen(text);
    jbyteArray bytes = (*env)->NewByteArray(env, length);
    if (bytes && length) (*env)->SetByteArrayRegion(env, bytes, 0, length, (jbyte *)text);
    tb_free(text);
    return bytes;
}

JNIEXPORT jlong JNICALL Java_org_thaibridge_probe_Edge_open(
        JNIEnv *env, jobject self, jstring path) {
    (void)self;
    const char *value = (*env)->GetStringUTFChars(env, path, NULL);
    if (!value) return 0;
    EdgeModel *model = tb_open(value);
    (*env)->ReleaseStringUTFChars(env, path, value);
    return (jlong)(intptr_t)model;
}

JNIEXPORT void JNICALL Java_org_thaibridge_probe_Edge_closeNative(
        JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    tb_close((EdgeModel *)(intptr_t)handle);
}

JNIEXPORT jbyteArray JNICALL Java_org_thaibridge_probe_Edge_wavNative(
        JNIEnv *env, jobject self, jlong handle, jstring path) {
    (void)self;
    const char *value = (*env)->GetStringUTFChars(env, path, NULL);
    if (!value) return NULL;
    char *text = tb_wav((EdgeModel *)(intptr_t)handle, value);
    (*env)->ReleaseStringUTFChars(env, path, value);
    return utf8(env, text);
}

JNIEXPORT jbyteArray JNICALL Java_org_thaibridge_probe_Edge_pcmNative(
        JNIEnv *env, jobject self, jlong handle, jshortArray pcm) {
    (void)self;
    jsize samples = (*env)->GetArrayLength(env, pcm);
    jshort *value = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!value) return NULL;
    char *text = tb_pcm((EdgeModel *)(intptr_t)handle, value, (size_t)samples);
    (*env)->ReleaseShortArrayElements(env, pcm, value, JNI_ABORT);
    return utf8(env, text);
}
