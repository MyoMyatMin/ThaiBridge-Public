#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

void *tb_keywords_open(void *model, const char *directory, const char *list);
void tb_keywords_close(void *entries);
char *tb_pcm_keywords(const void *model, const int16_t *pcm, size_t len,
                      const void *entries, char **boosted);
void tb_free(char *text);

JNIEXPORT jlong JNICALL Java_org_thaibridge_probe_Edge_keywordsOpen(
    JNIEnv *env, jobject self, jlong model, jstring directory, jbyteArray keywords) {
    (void)self;
    const char *path = (*env)->GetStringUTFChars(env, directory, NULL);
    if (!path) return 0;
    jsize length = (*env)->GetArrayLength(env, keywords);
    char *list = malloc((size_t)length + 1);
    void *entries = NULL;
    if (list) {
        (*env)->GetByteArrayRegion(env, keywords, 0, length, (jbyte *)list);
        list[length] = '\0';
        if (!(*env)->ExceptionCheck(env) && !memchr(list, '\0', (size_t)length)) {
            entries = tb_keywords_open((void *)(intptr_t)model, path, list);
        }
        free(list);
    }
    (*env)->ReleaseStringUTFChars(env, directory, path);
    return (jlong)(intptr_t)entries;
}

JNIEXPORT void JNICALL Java_org_thaibridge_probe_Edge_keywordsClose(
    JNIEnv *env, jobject self, jlong entries) {
    (void)env;
    (void)self;
    tb_keywords_close((void *)(intptr_t)entries);
}

JNIEXPORT jobjectArray JNICALL Java_org_thaibridge_probe_Edge_keywordsPcm(
    JNIEnv *env, jobject self, jlong model, jlong entries, jshortArray pcm) {
    (void)self;
    jsize length = (*env)->GetArrayLength(env, pcm);
    jshort *samples = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!samples) return NULL;
    char *boosted = NULL;
    char *original = tb_pcm_keywords((void *)(intptr_t)model, samples, (size_t)length,
                                     (void *)(intptr_t)entries, &boosted);
    (*env)->ReleaseShortArrayElements(env, pcm, samples, JNI_ABORT);
    jobjectArray result = NULL;
    if (original) {
        jclass type = (*env)->FindClass(env, "[B");
        if (type) result = (*env)->NewObjectArray(env, 2, type, NULL);
        char *values[] = {original, boosted};
        for (jsize i = 0; result && i < 2 && values[i]; ++i) {
            jsize size = (jsize)strlen(values[i]);
            jbyteArray bytes = (*env)->NewByteArray(env, size);
            if (!bytes) break;
            if (size) (*env)->SetByteArrayRegion(env, bytes, 0, size, (jbyte *)values[i]);
            if ((*env)->ExceptionCheck(env)) break;
            (*env)->SetObjectArrayElement(env, result, i, bytes);
            (*env)->DeleteLocalRef(env, bytes);
            if ((*env)->ExceptionCheck(env)) break;
        }
    }
    tb_free(original);
    tb_free(boosted);
    return result;
}
