#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <opus/opus.h>
#include <sodium.h>

static OpusEncoder *g_enc = NULL;
static OpusDecoder *g_dec = NULL;

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_init(JNIEnv *env, jclass cls) {
    if (sodium_init() < 0) return -1;
    int err = 0;
    if (!g_enc) {
        g_enc = opus_encoder_create(48000, 1, OPUS_APPLICATION_VOIP, &err);
        if (g_enc) {
            opus_encoder_ctl(g_enc, OPUS_SET_BITRATE(32000));
            opus_encoder_ctl(g_enc, OPUS_SET_INBAND_FEC(1));
        }
    }
    if (!g_dec) {
        g_dec = opus_decoder_create(48000, 2, &err);
    }
    return (g_enc && g_dec) ? 0 : -2;
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_close(JNIEnv *env, jclass cls) {
    if (g_enc) { opus_encoder_destroy(g_enc); g_enc = NULL; }
    if (g_dec) { opus_decoder_destroy(g_dec); g_dec = NULL; }
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_encode(
        JNIEnv *env, jclass cls, jshortArray pcm, jint frameSize, jbyteArray out) {
    if (!g_enc) return -1;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *buf = (*env)->GetByteArrayElements(env, out, NULL);
    jsize maxOut = (*env)->GetArrayLength(env, out);
    int n = opus_encode(g_enc, in, frameSize, (unsigned char *) buf, maxOut);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, buf, 0);
    return n;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_decode(
        JNIEnv *env, jclass cls, jbyteArray pkt, jint len, jshortArray pcmOut) {
    if (!g_dec) return -1;
    jbyte *in = pkt ? (*env)->GetByteArrayElements(env, pkt, NULL) : NULL;
    jshort *out = (*env)->GetShortArrayElements(env, pcmOut, NULL);
    int samples = opus_decode(g_dec, (const unsigned char *) in, len, out, 960, 0);
    if (in) (*env)->ReleaseByteArrayElements(env, pkt, in, JNI_ABORT);
    (*env)->ReleaseShortArrayElements(env, pcmOut, out, 0);
    return samples;
}

/* AEAD XChaCha20-Poly1305 (aead_xchacha20_poly1305_rtpsize):
 * 12-byte RTP header as AAD, 4-byte BE counter appended as 24-byte nonce (4 bytes + 20 zero bytes). */
JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_encryptAead(
        JNIEnv *env, jclass cls,
        jbyteArray keyArr, jbyteArray hdrArr, jint hdrLen,
        jbyteArray opusArr, jint opusLen, jint seqCounter, jbyteArray pktOut) {
    jbyte *key = (*env)->GetByteArrayElements(env, keyArr, NULL);
    jbyte *hdr = (*env)->GetByteArrayElements(env, hdrArr, NULL);
    jbyte *opus = (*env)->GetByteArrayElements(env, opusArr, NULL);
    jbyte *out = (*env)->GetByteArrayElements(env, pktOut, NULL);

    memcpy(out, hdr, (size_t) hdrLen);

    uint8_t nonce[24];
    memset(nonce, 0, sizeof(nonce));
    nonce[0] = (uint8_t) ((seqCounter >> 24) & 0xFF);
    nonce[1] = (uint8_t) ((seqCounter >> 16) & 0xFF);
    nonce[2] = (uint8_t) ((seqCounter >> 8) & 0xFF);
    nonce[3] = (uint8_t) (seqCounter & 0xFF);

    unsigned long long clen = 0;
    int rc = crypto_aead_xchacha20poly1305_ietf_encrypt(
            (unsigned char *) (out + hdrLen), &clen,
            (const unsigned char *) opus, (unsigned long long) opusLen,
            (const unsigned char *) hdr, (unsigned long long) hdrLen,
            NULL, nonce, (const unsigned char *) key);

    int total = -1;
    if (rc == 0) {
        memcpy(out + hdrLen + clen, nonce, 4);
        total = hdrLen + (int) clen + 4;
    }

    (*env)->ReleaseByteArrayElements(env, keyArr, key, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, hdrArr, hdr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, opusArr, opus, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, pktOut, out, 0);
    return total;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_decryptAead(
        JNIEnv *env, jclass cls,
        jbyteArray keyArr, jbyteArray pktArr, jint pktLen, jint hdrLen, jbyteArray opusOut) {
    if (pktLen < hdrLen + 16 + 4) return -1;
    jbyte *key = (*env)->GetByteArrayElements(env, keyArr, NULL);
    jbyte *pkt = (*env)->GetByteArrayElements(env, pktArr, NULL);
    jbyte *out = (*env)->GetByteArrayElements(env, opusOut, NULL);

    uint8_t nonce[24];
    memset(nonce, 0, sizeof(nonce));
    memcpy(nonce, pkt + pktLen - 4, 4);

    unsigned long long mlen = 0;
    int clen = pktLen - hdrLen - 4;
    int rc = crypto_aead_xchacha20poly1305_ietf_decrypt(
            (unsigned char *) out, &mlen, NULL,
            (const unsigned char *) (pkt + hdrLen), (unsigned long long) clen,
            (const unsigned char *) pkt, (unsigned long long) hdrLen,
            nonce, (const unsigned char *) key);

    (*env)->ReleaseByteArrayElements(env, keyArr, key, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, pktArr, pkt, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, opusOut, out, 0);
    return rc == 0 ? (jint) mlen : -1;
}
