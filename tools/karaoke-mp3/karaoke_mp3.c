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
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_open(
        JNIEnv *env, jobject self, jint sample_rate, jint bit_rate, jint channels, jboolean abr) {
    lame_global_flags *lame = lame_init();
    if (lame == NULL) return 0;
    lame_set_write_id3tag_automatic(lame, 0);
    if (lame_set_in_samplerate(lame, sample_rate) < 0 ||
        lame_set_out_samplerate(lame, sample_rate) < 0 ||
        lame_set_num_channels(lame, channels) < 0 ||
        lame_set_mode(lame, channels == 1 ? MONO : JOINT_STEREO) < 0 ||
        lame_set_VBR(lame, abr ? vbr_abr : vbr_off) < 0 ||
        (abr ? lame_set_VBR_mean_bitrate_kbps(lame, bit_rate) : lame_set_brate(lame, bit_rate)) < 0 ||
        lame_set_bWriteVbrTag(lame, 1) < 0 ||
        lame_set_quality(lame, 2) < 0 ||
        lame_init_params(lame) < 0) {
        lame_close(lame);
        return 0;
    }
    return (jlong)(uintptr_t)lame;
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_encode(
        JNIEnv *env, jobject self, jlong handle, jshortArray input, jint frames, jbyteArray output) {
    lame_global_flags *lame = encoder(handle);
    int channels = lame_get_num_channels(lame);
    int samples_count = frames * channels;
    if (frames < 0 || frames > EXPORT_BLOCK_FRAMES || samples_count > (*env)->GetArrayLength(env, input)) return -1;
    jshort samples[EXPORT_BLOCK_FRAMES * 2];
    unsigned char bytes[MP3_BUFFER_BYTES];
    (*env)->GetShortArrayRegion(env, input, 0, samples_count, samples);
    if ((*env)->ExceptionCheck(env)) return -1;
    int count = channels == 1
        ? lame_encode_buffer(lame, samples, samples, frames, bytes, sizeof(bytes))
        : lame_encode_buffer_interleaved(lame, samples, frames, bytes, sizeof(bytes));
    return copy_output(env, output, bytes, count);
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_flush(
        JNIEnv *env, jobject self, jlong handle, jbyteArray output) {
    unsigned char bytes[MP3_BUFFER_BYTES];
    int count = lame_encode_flush(encoder(handle), bytes, sizeof(bytes));
    return copy_output(env, output, bytes, count);
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_tag(
        JNIEnv *env, jobject self, jlong handle, jbyteArray output) {
    unsigned char bytes[MP3_BUFFER_BYTES];
    size_t count = lame_get_lametag_frame(encoder(handle), bytes, sizeof(bytes));
    if (count > sizeof(bytes)) return -1;
    return copy_output(env, output, bytes, (int)count);
}

JNIEXPORT void JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_close(
        JNIEnv *env, jobject self, jlong handle) {
    lame_close(encoder(handle));
}

JNIEXPORT jlong JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_decoderOpen(JNIEnv *env, jobject self) {
    return (jlong)(uintptr_t)hip_decode_init();
}

JNIEXPORT jint JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_decode(
        JNIEnv *env, jobject self, jlong handle, jbyteArray input, jint count, jint channels, jshortArray output) {
    unsigned char bytes[EXPORT_BLOCK_FRAMES];
    short left[1152], right[1152];
    jshort pcm[2304];
    if (count < 0 || count > sizeof(bytes) || count > (*env)->GetArrayLength(env, input)
        || (channels != 1 && channels != 2) || (*env)->GetArrayLength(env, output) < 1152 * channels) return -1;
    if (count > 0) (*env)->GetByteArrayRegion(env, input, 0, count, (jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) return -1;
    mp3data_struct info = {0};
    int frames = hip_decode1_headers((hip_t)(uintptr_t)handle, bytes, count, left, right, &info);
    if (frames <= 0) return frames;
    if (frames > 1152 || info.stereo != channels || info.samplerate != 44100) return -1;
    for (int i = 0; i < frames; i++) {
        pcm[i * channels] = left[i];
        if (channels == 2) pcm[i * channels + 1] = right[i];
    }
    (*env)->SetShortArrayRegion(env, output, 0, frames * channels, pcm);
    return frames;
}

JNIEXPORT void JNICALL
Java_com_pisces312_piscesplayer_data_audio_Mp3Native_decoderClose(JNIEnv *env, jobject self, jlong handle) {
    hip_decode_exit((hip_t)(uintptr_t)handle);
}
