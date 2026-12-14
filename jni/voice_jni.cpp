#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <string>
#include <unordered_map>
#include <mutex>
#include <opus/opus.h>
#include <sodium.h>
#include <dave/dave.h>

static OpusEncoder *g_enc = NULL;
static OpusDecoder *g_dec = NULL;

static std::mutex g_dave_mtx;
static DAVESessionHandle g_session = NULL;
static DAVEEncryptorHandle g_encryptor = NULL;
static std::unordered_map<std::string, DAVEDecryptorHandle> g_decryptors;
static std::string g_self_uid;
static uint16_t g_proto_ver = 0;

static void on_mls_failure(const char *source, const char *reason, void *userData) {
    (void) source; (void) reason; (void) userData;
}

static DAVEDecryptorHandle get_or_create_decryptor_locked(const std::string &uid) {
    auto it = g_decryptors.find(uid);
    if (it != g_decryptors.end()) return it->second;
    DAVEDecryptorHandle dec = daveDecryptorCreate();
    if (g_proto_ver == 0) {
        daveDecryptorTransitionToPassthroughMode(dec, true);
    } else if (g_session) {
        DAVEKeyRatchetHandle kr = daveSessionGetKeyRatchet(g_session, uid.c_str());
        if (kr) {
            daveDecryptorTransitionToKeyRatchet(dec, kr);
            daveKeyRatchetDestroy(kr);
        }
        daveDecryptorTransitionToPassthroughMode(dec, false);
    }
    g_decryptors[uid] = dec;
    return dec;
}

extern "C" {

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_init(JNIEnv *env, jclass cls, jint encRate) {
    (void) env; (void) cls;
    if (sodium_init() < 0) return -1;
    int err = 0;
    if (g_enc) { opus_encoder_destroy(g_enc); g_enc = NULL; }
    g_enc = opus_encoder_create((opus_int32) encRate, 1, OPUS_APPLICATION_VOIP, &err);
    if (g_enc) {
        opus_encoder_ctl(g_enc, OPUS_SET_BITRATE(32000));
        opus_encoder_ctl(g_enc, OPUS_SET_INBAND_FEC(1));
    }
    if (!g_dec) {
        g_dec = opus_decoder_create(48000, 2, &err);
    }
    return (g_enc && g_dec) ? 0 : -2;
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_close(JNIEnv *env, jclass cls) {
    (void) env; (void) cls;
    if (g_enc) { opus_encoder_destroy(g_enc); g_enc = NULL; }
    if (g_dec) { opus_decoder_destroy(g_dec); g_dec = NULL; }
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_encode(
        JNIEnv *env, jclass cls, jshortArray pcm, jint frameSize, jbyteArray out) {
    (void) cls;
    if (!g_enc) return -1;
    jshort *in = env->GetShortArrayElements(pcm, NULL);
    jbyte *buf = env->GetByteArrayElements(out, NULL);
    jsize maxOut = env->GetArrayLength(out);
    int n = opus_encode(g_enc, in, frameSize, (unsigned char *) buf, maxOut);
    env->ReleaseShortArrayElements(pcm, in, JNI_ABORT);
    env->ReleaseByteArrayElements(out, buf, 0);
    return n;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_decode(
        JNIEnv *env, jclass cls, jbyteArray pkt, jint len, jshortArray pcmOut) {
    (void) cls;
    if (!g_dec) return -1;
    jbyte *in = pkt ? env->GetByteArrayElements(pkt, NULL) : NULL;
    jshort *out = env->GetShortArrayElements(pcmOut, NULL);
    int samples = opus_decode(g_dec, (const unsigned char *) in, len, out, 960, 0);
    if (in) env->ReleaseByteArrayElements(pkt, in, JNI_ABORT);
    env->ReleaseShortArrayElements(pcmOut, out, 0);
    return samples;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_encryptAead(
        JNIEnv *env, jclass cls,
        jbyteArray keyArr, jbyteArray hdrArr, jint hdrLen,
        jbyteArray opusArr, jint opusLen, jint seqCounter, jbyteArray pktOut) {
    (void) cls;
    jbyte *key = env->GetByteArrayElements(keyArr, NULL);
    jbyte *hdr = env->GetByteArrayElements(hdrArr, NULL);
    jbyte *opus = env->GetByteArrayElements(opusArr, NULL);
    jbyte *out = env->GetByteArrayElements(pktOut, NULL);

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

    env->ReleaseByteArrayElements(keyArr, key, JNI_ABORT);
    env->ReleaseByteArrayElements(hdrArr, hdr, JNI_ABORT);
    env->ReleaseByteArrayElements(opusArr, opus, JNI_ABORT);
    env->ReleaseByteArrayElements(pktOut, out, 0);
    return total;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_decryptAead(
        JNIEnv *env, jclass cls,
        jbyteArray keyArr, jbyteArray pktArr, jint pktLen, jint hdrLen, jbyteArray opusOut) {
    (void) cls;
    if (pktLen < hdrLen + 16 + 4) return -1;
    jbyte *key = env->GetByteArrayElements(keyArr, NULL);
    jbyte *pkt = env->GetByteArrayElements(pktArr, NULL);
    jbyte *out = env->GetByteArrayElements(opusOut, NULL);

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

    env->ReleaseByteArrayElements(keyArr, key, JNI_ABORT);
    env->ReleaseByteArrayElements(pktArr, pkt, JNI_ABORT);
    env->ReleaseByteArrayElements(opusOut, out, 0);
    return rc == 0 ? (jint) mlen : -1;
}

// ---- DAVE (libdave) ----

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveInit(
        JNIEnv *env, jclass cls, jlong groupId, jstring selfUid, jint version) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    const char *uid = env->GetStringUTFChars(selfUid, NULL);
    g_self_uid = uid ? uid : "";
    if (uid) env->ReleaseStringUTFChars(selfUid, uid);

    if (!g_session) {
        g_session = daveSessionCreate(NULL, NULL, on_mls_failure, NULL);
    }
    if (!g_encryptor) {
        g_encryptor = daveEncryptorCreate();
    }
    g_proto_ver = (uint16_t) version;
    if (version > 0) {
        daveSessionInit(g_session, (uint16_t) version, (uint64_t) groupId, g_self_uid.c_str());
    } else {
        daveSessionReset(g_session);
    }
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveDestroy(JNIEnv *env, jclass cls) {
    (void) env; (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    for (auto &kv : g_decryptors) {
        if (kv.second) daveDecryptorDestroy(kv.second);
    }
    g_decryptors.clear();
    if (g_encryptor) { daveEncryptorDestroy(g_encryptor); g_encryptor = NULL; }
    if (g_session) { daveSessionDestroy(g_session); g_session = NULL; }
    g_proto_ver = 0;
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveSetExternalSender(
        JNIEnv *env, jclass cls, jbyteArray data) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return;
    jbyte *b = env->GetByteArrayElements(data, NULL);
    jsize len = env->GetArrayLength(data);
    daveSessionSetExternalSender(g_session, (const uint8_t *) b, (size_t) len);
    env->ReleaseByteArrayElements(data, b, JNI_ABORT);
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveAddUser(JNIEnv *env, jclass cls, jstring uidStr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return;
    const char *uid = env->GetStringUTFChars(uidStr, NULL);
    if (uid) {
        daveSessionAddRecognizedUser(g_session, uid);
        env->ReleaseStringUTFChars(uidStr, uid);
    }
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveRemoveUser(JNIEnv *env, jclass cls, jstring uidStr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return;
    const char *uid = env->GetStringUTFChars(uidStr, NULL);
    if (uid) {
        daveSessionRemoveRecognizedUser(g_session, uid);
        env->ReleaseStringUTFChars(uidStr, uid);
    }
}

JNIEXPORT jbyteArray JNICALL Java_com_s1cord_VoiceNative_daveGetKeyPackage(JNIEnv *env, jclass cls) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return NULL;
    uint8_t *kp = NULL;
    size_t len = 0;
    daveSessionGetMarshalledKeyPackage(g_session, &kp, &len);
    if (!kp || len == 0) {
        if (kp) daveFree(kp);
        return NULL;
    }
    jbyteArray arr = env->NewByteArray((jsize) len);
    env->SetByteArrayRegion(arr, 0, (jsize) len, (const jbyte *) kp);
    daveFree(kp);
    return arr;
}

JNIEXPORT jbyteArray JNICALL Java_com_s1cord_VoiceNative_daveProcessProposals(
        JNIEnv *env, jclass cls, jbyteArray propArr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return NULL;
    jbyte *p = env->GetByteArrayElements(propArr, NULL);
    jsize plen = env->GetArrayLength(propArr);
    uint8_t *out = NULL;
    size_t outLen = 0;
    daveSessionProcessProposals(g_session, (const uint8_t *) p, (size_t) plen, &out, &outLen);
    env->ReleaseByteArrayElements(propArr, p, JNI_ABORT);
    if (!out || outLen == 0) {
        if (out) daveFree(out);
        return NULL;
    }
    jbyteArray arr = env->NewByteArray((jsize) outLen);
    env->SetByteArrayRegion(arr, 0, (jsize) outLen, (const jbyte *) out);
    daveFree(out);
    return arr;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_daveProcessCommit(
        JNIEnv *env, jclass cls, jbyteArray commitArr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return -1;
    jbyte *c = env->GetByteArrayElements(commitArr, NULL);
    jsize clen = env->GetArrayLength(commitArr);
    DAVECommitResultHandle res = daveSessionProcessCommit(g_session, (const uint8_t *) c, (size_t) clen);
    env->ReleaseByteArrayElements(commitArr, c, JNI_ABORT);
    int rc = 0;
    if (daveCommitResultIsFailed(res)) rc = -1;
    else if (daveCommitResultIsIgnored(res)) rc = 1;
    daveCommitResultDestroy(res);
    return rc;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_daveProcessWelcome(
        JNIEnv *env, jclass cls, jbyteArray welcomeArr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    if (!g_session) return -1;
    jbyte *w = env->GetByteArrayElements(welcomeArr, NULL);
    jsize wlen = env->GetArrayLength(welcomeArr);
    DAVEWelcomeResultHandle res = daveSessionProcessWelcome(g_session, (const uint8_t *) w, (size_t) wlen);
    env->ReleaseByteArrayElements(welcomeArr, w, JNI_ABORT);
    int rc = res ? 0 : -1;
    if (res) daveWelcomeResultDestroy(res);
    return rc;
}

JNIEXPORT void JNICALL Java_com_s1cord_VoiceNative_daveExecuteTransition(
        JNIEnv *env, jclass cls, jint protoVer, jint ssrc) {
    (void) env; (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    g_proto_ver = (uint16_t) protoVer;
    if (!g_encryptor) return;
    if (protoVer == 0 || !g_session) {
        daveEncryptorSetPassthroughMode(g_encryptor, true);
        for (auto &kv : g_decryptors) {
            if (kv.second) daveDecryptorTransitionToPassthroughMode(kv.second, true);
        }
        return;
    }
    daveEncryptorAssignSsrcToCodec(g_encryptor, (uint32_t) ssrc, DAVE_CODEC_OPUS);
    DAVEKeyRatchetHandle kr = daveSessionGetKeyRatchet(g_session, g_self_uid.c_str());
    if (kr) {
        daveEncryptorSetKeyRatchet(g_encryptor, kr);
        daveKeyRatchetDestroy(kr);
    }
    daveEncryptorSetPassthroughMode(g_encryptor, false);
    for (auto &kv : g_decryptors) {
        if (!kv.second) continue;
        DAVEKeyRatchetHandle dkr = daveSessionGetKeyRatchet(g_session, kv.first.c_str());
        if (dkr) {
            daveDecryptorTransitionToKeyRatchet(kv.second, dkr);
            daveKeyRatchetDestroy(dkr);
        }
        daveDecryptorTransitionToPassthroughMode(kv.second, false);
    }
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_daveEncrypt(
        JNIEnv *env, jclass cls, jint ssrc, jbyteArray opusArr, jint opusLen, jbyteArray outArr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    jbyte *in = env->GetByteArrayElements(opusArr, NULL);
    jbyte *out = env->GetByteArrayElements(outArr, NULL);
    jsize cap = env->GetArrayLength(outArr);
    size_t written = 0;
    int rc = -1;
    if (g_encryptor && g_proto_ver > 0) {
        DAVEEncryptorResultCode res = daveEncryptorEncrypt(
                g_encryptor, DAVE_MEDIA_TYPE_AUDIO, (uint32_t) ssrc,
                (const uint8_t *) in, (size_t) opusLen,
                (uint8_t *) out, (size_t) cap, &written);
        if (res == DAVE_ENCRYPTOR_RESULT_CODE_SUCCESS) rc = (int) written;
    } else {
        if (opusLen <= cap) {
            memcpy(out, in, (size_t) opusLen);
            rc = opusLen;
        }
    }
    env->ReleaseByteArrayElements(opusArr, in, JNI_ABORT);
    env->ReleaseByteArrayElements(outArr, out, 0);
    return rc;
}

JNIEXPORT jint JNICALL Java_com_s1cord_VoiceNative_daveDecrypt(
        JNIEnv *env, jclass cls, jstring uidStr, jbyteArray inArr, jint inLen, jbyteArray outArr) {
    (void) cls;
    std::lock_guard<std::mutex> lk(g_dave_mtx);
    const char *uid = env->GetStringUTFChars(uidStr, NULL);
    std::string suid = uid ? uid : "";
    if (uid) env->ReleaseStringUTFChars(uidStr, uid);

    jbyte *in = env->GetByteArrayElements(inArr, NULL);
    jbyte *out = env->GetByteArrayElements(outArr, NULL);
    jsize cap = env->GetArrayLength(outArr);
    size_t written = 0;
    int rc = -1;
    if (g_proto_ver > 0 && !suid.empty()) {
        DAVEDecryptorHandle dec = get_or_create_decryptor_locked(suid);
        DAVEDecryptorResultCode res = daveDecryptorDecrypt(
                dec, DAVE_MEDIA_TYPE_AUDIO,
                (const uint8_t *) in, (size_t) inLen,
                (uint8_t *) out, (size_t) cap, &written);
        if (res == DAVE_DECRYPTOR_RESULT_CODE_SUCCESS) rc = (int) written;
    } else {
        if (inLen <= cap) {
            memcpy(out, in, (size_t) inLen);
            rc = inLen;
        }
    }
    env->ReleaseByteArrayElements(inArr, in, JNI_ABORT);
    env->ReleaseByteArrayElements(outArr, out, 0);
    return rc;
}

} // extern "C"
