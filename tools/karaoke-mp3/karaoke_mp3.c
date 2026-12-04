// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <stdint.h>
#include "lame.h"

#define EXPORT_BLOCK_FRAMES 4096
#define MP3_BUFFER_BYTES (EXPORT_BLOCK_FRAMES * 5 / 4 + 7200)

static lame_global_flags *encoder(jlong handle) {
    return (lame_global_flags *)(uintptr_t)handle;
}

static jint copy_output(JNIEnv *env, jbyteArray output, const unsigned char *bytes, int count) {
    if (count > (*env)->GetArrayLength(env, output)) return -1;
    if (count > 0) (*env)->SetByteArrayRegion(env, output, 0, count, (const jbyte *)bytes);
    return count;
}

JNIEXPORT jlong JNICALL
Java_com_pisces312_piscesplayer_data_karaoke_KaraokeMp3Native_open(
        JNIEnv *env, jobject self, jint sample_rate, jint bit_rate) {
    lame_global_flags *lame = lame_init();
    if (lame == NULL) return 0;
    lame_set_write_id3tag_automatic(lame, 0);
    if (lame_set_in_samplerate(lame, sample_rate) < 0 ||
        lame_set_out_samplerate(lame, sample_rate) < 0 ||
        lame_set_num_channels(lame, 2) < 0 ||
        lame_set_mode(lame, JOINT_STEREO) < 0 ||
        lame_set_VBR(lame, vbr_off) < 0 ||
        lame_set_brate(lame, bit_rate) < 0 ||
        lame_set_bWriteVbrTag(lame, 1) < 0 ||
        lame_set_quality(lame, 2) < 0 ||
        lame_init_params(lame) < 0) {
        lame_close(lame);
        return 0;
    }
    return (jlong)(uintptr_t)lame;
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_karaoke_KaraokeMp3Native_encode(
        JNIEnv *env, jobject self, jlong handle, jshortArray input, jint frames, jbyteArray output) {
    if (frames < 0 || frames > EXPORT_BLOCK_FRAMES || frames * 2 > (*env)->GetArrayLength(env, input)) return -1;
    jshort samples[EXPORT_BLOCK_FRAMES * 2];
    unsigned char bytes[MP3_BUFFER_BYTES];
    (*env)->GetShortArrayRegion(env, input, 0, frames * 2, samples);
    if ((*env)->ExceptionCheck(env)) return -1;
    int count = lame_encode_buffer_interleaved(encoder(handle), samples, frames, bytes, sizeof(bytes));
    return copy_output(env, output, bytes, count);
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_karaoke_KaraokeMp3Native_flush(
        JNIEnv *env, jobject self, jlong handle, jbyteArray output) {
    unsigned char bytes[MP3_BUFFER_BYTES];
    int count = lame_encode_flush(encoder(handle), bytes, sizeof(bytes));
    return copy_output(env, output, bytes, count);
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_karaoke_KaraokeMp3Native_tag(
        JNIEnv *env, jobject self, jlong handle, jbyteArray output) {
    unsigned char bytes[MP3_BUFFER_BYTES];
    size_t count = lame_get_lametag_frame(encoder(handle), bytes, sizeof(bytes));
    if (count > sizeof(bytes)) return -1;
    return copy_output(env, output, bytes, (int)count);
}

JNIEXPORT void JNICALL
Java_com_pisces312_piscesplayer_data_karaoke_KaraokeMp3Native_close(
        JNIEnv *env, jobject self, jlong handle) {
    lame_close(encoder(handle));
}
