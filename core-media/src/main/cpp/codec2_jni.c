// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// JNI glue for org.highbridge.core.media.NativeCodec2. Encodes whole buffers of 8 kHz 16-bit PCM.
#include <jni.h>
#include <stdint.h>
#include <limits.h>
#include "codec2/codec2.h"

JNIEXPORT jlong JNICALL
Java_org_highbridge_core_media_NativeCodec2_nativeCreate(JNIEnv *env, jobject thiz, jint mode) {
    struct CODEC2 *c2 = codec2_create(mode);
    return (jlong)(intptr_t)c2;
}

JNIEXPORT void JNICALL
Java_org_highbridge_core_media_NativeCodec2_nativeDestroy(JNIEnv *env, jobject thiz, jlong handle) {
    struct CODEC2 *c2 = (struct CODEC2 *)(intptr_t)handle;
    if (c2) codec2_destroy(c2);
}

JNIEXPORT jbyteArray JNICALL
Java_org_highbridge_core_media_NativeCodec2_nativeEncode(JNIEnv *env, jobject thiz, jlong handle, jshortArray pcm) {
    struct CODEC2 *c2 = (struct CODEC2 *)(intptr_t)handle;
    if (!c2 || !pcm) return (*env)->NewByteArray(env, 0);
    int spf = codec2_samples_per_frame(c2);
    int bpf = codec2_bytes_per_frame(c2);
    jsize n = (*env)->GetArrayLength(env, pcm);
    int frames = n / spf;
    jbyteArray out = (*env)->NewByteArray(env, frames * bpf);
    if (!out || frames == 0) return out;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!in) return NULL;
    jbyte *bits = (*env)->GetByteArrayElements(env, out, NULL);
    if (!bits) {
        (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
        return NULL;
    }
    for (int f = 0; f < frames; f++)
        codec2_encode(c2, (unsigned char *)bits + f * bpf, in + f * spf);
    (*env)->ReleaseByteArrayElements(env, out, bits, 0);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    return out;
}

JNIEXPORT jshortArray JNICALL
Java_org_highbridge_core_media_NativeCodec2_nativeDecode(JNIEnv *env, jobject thiz, jlong handle, jbyteArray enc) {
    struct CODEC2 *c2 = (struct CODEC2 *)(intptr_t)handle;
    if (!c2 || !enc) return (*env)->NewShortArray(env, 0);
    int spf = codec2_samples_per_frame(c2);
    int bpf = codec2_bytes_per_frame(c2);
    jsize n = (*env)->GetArrayLength(env, enc);
    int frames = n / bpf;
    if (frames > INT_MAX / spf) {
        jclass ex = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
        if (ex) (*env)->ThrowNew(env, ex, "Decoded audio exceeds the maximum array length");
        return NULL;
    }
    jshortArray out = (*env)->NewShortArray(env, frames * spf);
    if (!out || frames == 0) return out;
    jbyte *in = (*env)->GetByteArrayElements(env, enc, NULL);
    if (!in) return NULL;
    jshort *pcm = (*env)->GetShortArrayElements(env, out, NULL);
    if (!pcm) {
        (*env)->ReleaseByteArrayElements(env, enc, in, JNI_ABORT);
        return NULL;
    }
    for (int f = 0; f < frames; f++)
        codec2_decode(c2, pcm + f * spf, (const unsigned char *)in + f * bpf);
    (*env)->ReleaseShortArrayElements(env, out, pcm, 0);
    (*env)->ReleaseByteArrayElements(env, enc, in, JNI_ABORT);
    return out;
}
