#include <jni.h>
#include "radar.h"

// The bridge borrows whole arrays. No critical section spans a search or a render.
JNIEXPORT jint JNICALL Java_cz_majkey_pocasicesko_ui_RadarBlood_compute(
        JNIEnv *env, jobject self, jintArray from, jintArray to,
        jfloatArray dx, jfloatArray dy, jintArray out, jint w, jint h, jint ow, jint oh, jfloat t) {
    (void)self;
    if (!from || !to || !dx || !dy || (*env)->IsSameObject(env, dx, dy)) return 0;
    if (out && ((*env)->IsSameObject(env, from, out) || (*env)->IsSameObject(env, to, out))) return 0;
    const jsize na = (*env)->GetArrayLength(env, from);
    const jsize nb = (*env)->GetArrayLength(env, to);
    const jsize nx = (*env)->GetArrayLength(env, dx);
    const jsize ny = (*env)->GetArrayLength(env, dy);
    const jsize n = out ? (*env)->GetArrayLength(env, out) : 0;
    jint result = 0;
    jint *a = (*env)->GetIntArrayElements(env, from, NULL);
    jint *b = a ? (*env)->GetIntArrayElements(env, to, NULL) : NULL;
    jfloat *x = b ? (*env)->GetFloatArrayElements(env, dx, NULL) : NULL;
    jfloat *y = x ? (*env)->GetFloatArrayElements(env, dy, NULL) : NULL;
    jint *pixels = out && y ? (*env)->GetIntArrayElements(env, out, NULL) : NULL;
    if (y && (!out || pixels)) {
        const uint32_t *first = (const uint32_t *)a;
        const uint32_t *second = (const uint32_t *)b;
        result = pixels
            ? radar_render(first, na, second, nb, x, nx, y, ny, (uint32_t *)pixels, n, w, h, ow, oh, t)
            : radar_match(first, na, second, nb, x, nx, y, ny, w, h);
        if (blood_last_trap_code() != 0) result = 0;
    }
    const jint write_field = !out && result == 1 ? 0 : JNI_ABORT;
    if (pixels) (*env)->ReleaseIntArrayElements(env, out, pixels, result == 1 ? 0 : JNI_ABORT);
    if (y) (*env)->ReleaseFloatArrayElements(env, dy, y, write_field);
    if (x) (*env)->ReleaseFloatArrayElements(env, dx, x, write_field);
    if (b) (*env)->ReleaseIntArrayElements(env, to, b, JNI_ABORT);
    if (a) (*env)->ReleaseIntArrayElements(env, from, a, JNI_ABORT);
    return result;
}
