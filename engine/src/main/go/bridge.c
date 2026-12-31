#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "_cgo_export.h"

// Strings cross JNI as UTF-8 byte arrays: JNI's own string calls use "modified
// UTF-8", which corrupts file names that contain emoji.
static char *to_c(JNIEnv *env, jbyteArray in) {
    jsize n = (*env)->GetArrayLength(env, in);
    char *buf = malloc((size_t) n + 1);
    if (buf == NULL) return NULL;
    (*env)->GetByteArrayRegion(env, in, 0, n, (jbyte *) buf);
    buf[n] = 0;
    return buf;
}

static jbyteArray to_java(JNIEnv *env, const char *s) {
    jsize n = (jsize) strlen(s);
    jbyteArray out = (*env)->NewByteArray(env, n);
    if (out != NULL) (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) s);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_com_riyadm_syncpipit_engine_NativeEngine_init(JNIEnv *env, jclass clazz, jbyteArray options) {
    char *in = to_c(env, options);
    char *err = spInit(in);
    free(in);
    if (err == NULL) return NULL;
    jbyteArray out = to_java(env, err);
    spFree(err);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_com_riyadm_syncpipit_engine_NativeEngine_rpc(JNIEnv *env, jclass clazz, jbyteArray method, jbyteArray input, jintArray status) {
    char *m = to_c(env, method);
    char *in = to_c(env, input);
    int code = 500;
    char *res = spRpc(m, in, &code);
    free(m);
    free(in);
    jint c = code;
    (*env)->SetIntArrayRegion(env, status, 0, 1, &c);
    jbyteArray out = to_java(env, res);
    spFree(res);
    return out;
}
