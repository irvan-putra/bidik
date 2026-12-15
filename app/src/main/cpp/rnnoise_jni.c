/* JNI bridge to rnnoise: one 480-sample frame at a time, 48 kHz mono.
 *
 * rnnoise wants float samples in the 16-bit range and processes exactly
 * 480 samples per call, so the Kotlin side hands over a ShortArray of
 * that length and gets it back denoised. The returned int is the voice
 * activity probability rnnoise reports for the frame (0..1 scaled to
 * 0..32767), which the Kotlin side only logs.
 */
#include <jni.h>
#include <stdint.h>
#include <math.h>
#include "rnnoise.h"

#define BIDIK_FRAME 480

JNIEXPORT jlong JNICALL
Java_com_vanipy_bidik_Rnnoise_nativeCreate(JNIEnv *env, jobject thiz) {
    (void) env;
    (void) thiz;
    DenoiseState *state = rnnoise_create(NULL);
    return (jlong) (intptr_t) state;
}

JNIEXPORT void JNICALL
Java_com_vanipy_bidik_Rnnoise_nativeDestroy(JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    if (handle != 0) {
        rnnoise_destroy((DenoiseState *) (intptr_t) handle);
    }
}

JNIEXPORT jint JNICALL
Java_com_vanipy_bidik_Rnnoise_nativeProcess(
        JNIEnv *env, jobject thiz, jlong handle, jshortArray pcm) {
    (void) thiz;
    if (handle == 0 || pcm == NULL) return -1;
    if ((*env)->GetArrayLength(env, pcm) != BIDIK_FRAME) return -2;
    jshort samples[BIDIK_FRAME];
    (*env)->GetShortArrayRegion(env, pcm, 0, BIDIK_FRAME, samples);
    float frame[BIDIK_FRAME];
    for (int i = 0; i < BIDIK_FRAME; i++) frame[i] = (float) samples[i];
    int voice = rnnoise_process_frame((DenoiseState *) (intptr_t) handle, frame, frame);
    for (int i = 0; i < BIDIK_FRAME; i++) {
        float value = frame[i];
        if (value > 32767.0f) value = 32767.0f;
        if (value < -32768.0f) value = -32768.0f;
        samples[i] = (jshort) (value >= 0.0f ? (value + 0.5f) : (value - 0.5f));
    }
    (*env)->SetShortArrayRegion(env, pcm, 0, BIDIK_FRAME, samples);
    return voice;
}
