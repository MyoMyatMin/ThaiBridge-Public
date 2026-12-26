#include <jni.h>
#include "vad.h"

JNIEXPORT jint JNICALL Java_org_thaibridge_app_NativeVad_step(
    JNIEnv *env, jobject self, jintArray saved, jshortArray pcm, jint offset,
    jint count, jboolean quiet, jboolean end) {
    (void)self;
    jint values[3];
    int16_t window[TB_VAD_WINDOW];
    (*env)->GetIntArrayRegion(env, saved, 0, 3, values);
    if ((*env)->ExceptionCheck(env)) return 0;
    if (count) {
        (*env)->GetShortArrayRegion(env, pcm, offset, count, window);
        if ((*env)->ExceptionCheck(env)) return 0;
    }
    TBVad state = {.buffered = values[0], .quiet = values[1], .voiced = values[2]};
    const int result = tb_vad_step(&state, window, count, quiet, end);
    const jint updated[3] = {state.buffered, state.quiet, state.voiced};
    (*env)->SetIntArrayRegion(env, saved, 0, 3, updated);
    return result;
}
