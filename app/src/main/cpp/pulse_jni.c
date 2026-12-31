/* Connects Java to the Blood library built from core/pulsecore.blood. */
#include <jni.h>
#include <stdlib.h>
#include "pulse.h"

JNIEXPORT jbyteArray JNICALL
Java_com_pulseai_browser_Core_call(JNIEnv *env, jclass cls, jint op, jbyteArray input) {
    (void)cls;
    __typeof__(&pulse_rank) ops[] = {pulse_rank, pulse_passages, pulse_simplify, pulse_resolve,
        pulse_external, pulse_health, pulse_update, pulse_next_tab, pulse_page,
        pulse_links, pulse_robots, pulse_find};
    if (op < 0 || op >= (jint)(sizeof ops / sizeof ops[0])) return NULL;
    jsize n = (*env)->GetArrayLength(env, input);
    jbyte *in = (*env)->GetByteArrayElements(env, input, NULL);
    if (!in) return NULL;
    jbyteArray result = NULL;
    uint8_t *out = NULL;
    size_t size = 0;
    for (int pass = 0; pass < 2; pass++) {
        size = ops[op]((const uint8_t *)in, n, out, size);
        if (blood_last_trap_code() != 0) goto done;
        if (pass == 0) {
            out = malloc(size ? size : 1);
            if (!out) goto done;
        }
    }
    result = (*env)->NewByteArray(env, (jsize)size);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, (jsize)size, (const jbyte *)out);
done:
    free(out);
    (*env)->ReleaseByteArrayElements(env, input, in, JNI_ABORT);
    return result;
}
