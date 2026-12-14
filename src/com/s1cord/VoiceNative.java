package com.s1cord;

public class VoiceNative {
    static {
        System.loadLibrary("voice_jni");
    }

    public static native int init(int encRate);
    public static native void close();
    public static native int encode(short[] pcm, int frameSize, byte[] out);
    public static native int decode(byte[] pkt, int len, short[] pcmOut);
    public static native int encryptAead(
            byte[] key, byte[] hdr, int hdrLen,
            byte[] opus, int opusLen, int seqCounter, byte[] pktOut);
    public static native int decryptAead(
            byte[] key, byte[] pkt, int pktLen, int hdrLen, byte[] opusOut);

    public static native void daveInit(long groupId, String selfUid, int version);
    public static native void daveDestroy();
    public static native void daveSetExternalSender(byte[] data);
    public static native void daveAddUser(String userId);
    public static native void daveRemoveUser(String userId);
    public static native byte[] daveGetKeyPackage();
    public static native byte[] daveProcessProposals(byte[] proposals);
    public static native int daveProcessCommit(byte[] commit);
    public static native int daveProcessWelcome(byte[] welcome);
    public static native void daveExecuteTransition(int protoVer, int ssrc);
    public static native int daveEncrypt(int ssrc, byte[] opus, int opusLen, byte[] out);
    public static native int daveDecrypt(String userId, byte[] in, int inLen, byte[] out);
}
