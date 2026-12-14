package com.s1cord;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Discord Voice Call client (Voice Gateway v8 + DAVE E2EE + Opus/AEAD RTP).
 */
public class VoiceClient {
    public interface Callback {
        void onState(String state);
        void onError(String err);
    }

    private Callback cb;
    private Ws mainWs, voiceWs;
    private Timer mainHb, voiceHb;
    private DatagramSocket udp;
    private InetAddress voiceAddr;
    private int voicePort;

    private volatile boolean active;
    private volatile boolean muted;
    private volatile boolean deafened;

    private String targetGuildId, targetChannelId, targetName, targetAvatar;
    private String myUserId, sessionId, voiceToken, voiceEndpoint;
    private int mainSeq = -1;
    private int ssrc;
    private byte[] secretKey;
    private long connectedAtMs;
    private String currentState;

    private int daveVersion = 0;
    private final ConcurrentHashMap<Integer, String> ssrcToUser = new ConcurrentHashMap<Integer, String>();
    private final ConcurrentHashMap<Integer, Integer> pendingTransitions = new ConcurrentHashMap<Integer, Integer>();

    private AudioRecord recorder;
    private AudioTrack player;
    private Timer ringbackTimer;
    private android.media.ToneGenerator toneGen;
    private volatile boolean speaker = true;

    public VoiceClient(Callback cb) {
        this.cb = cb;
    }

    public void setCallback(Callback cb) {
        this.cb = cb;
    }

    public String getTargetName() { return targetName; }
    public String getTargetAvatar() { return targetAvatar; }
    public String getCurrentState() { return currentState; }
    public long getConnectedAtMs() { return connectedAtMs; }
    public boolean isSpeaker() { return speaker; }
    public void setSpeaker(boolean s) {
        this.speaker = s;
        try {
            AudioManager am = (AudioManager) App.inst.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am != null) am.setSpeakerphoneOn(s);
        } catch (Exception ignored) {}
    }

    public boolean isActive() { return active; }
    public boolean isMuted() { return muted; }
    public void setMuted(boolean m) { this.muted = m; }
    public boolean isDeafened() { return deafened; }
    public void setDeafened(boolean d) { this.deafened = d; }

    private int recRate = 48000;
    private int recFrameSamples = 960;

    public void join(final String guildId, final String channelId, final String channelName) {
        join(guildId, channelId, channelName, null, true);
    }

    public void join(final String guildId, final String channelId, final String channelName,
                     final String avatarUrl, final boolean ringRemote) {
        leave();
        App.log("join guild=" + guildId + " chan=" + channelId);
        if (VoiceNative.init(48000) != 0) {
            App.log("VoiceNative.init failed");
            postError("Failed to init native Opus/Sodium");
            return;
        }
        myUserId = Api.myUserId;
        active = true;
        targetGuildId = guildId;
        targetChannelId = channelId;
        targetName = channelName;
        targetAvatar = avatarUrl;
        connectedAtMs = 0;
        sessionId = null;
        voiceToken = null;
        voiceEndpoint = null;
        daveVersion = 0;
        ssrcToUser.clear();
        pendingTransitions.clear();
        setSpeaker(true);
        postState("Calling " + channelName + "...");

        if ("@me".equals(guildId) && ringRemote) {
            startRingback();
            new Thread(new Runnable() {
                public void run() {
                    try { Api.ringCall(channelId); } catch (Exception ignored) {}
                }
            }).start();
        }

        new Thread(new Runnable() {
            public void run() {
                try {
                    startMainGateway();
                } catch (Exception e) {
                    postError("Gateway error: " + e.getMessage());
                    leave();
                }
            }
        }).start();
    }

    private void startRingback() {
        stopRingback();
        try {
            toneGen = new android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 55);
            ringbackTimer = new Timer();
            ringbackTimer.scheduleAtFixedRate(new TimerTask() {
                public void run() {
                    if (!active || toneGen == null) return;
                    try {
                        toneGen.startTone(android.media.ToneGenerator.TONE_SUP_RINGTONE, 1000);
                    } catch (Exception ignored) {}
                }
            }, 200, 3000);
        } catch (Exception ignored) {}
    }

    private void stopRingback() {
        if (ringbackTimer != null) { ringbackTimer.cancel(); ringbackTimer = null; }
        if (toneGen != null) {
            try { toneGen.stopTone(); toneGen.release(); } catch (Exception ignored) {}
            toneGen = null;
        }
    }

    public void leave() {
        active = false;
        stopRingback();
        final String cid = targetChannelId;
        final String gid = targetGuildId;
        final Ws mws = mainWs;
        final Ws vws = voiceWs;
        final DatagramSocket usock = udp;
        mainWs = null;
        voiceWs = null;
        udp = null;
        if (mainHb != null) { mainHb.cancel(); mainHb = null; }
        if (voiceHb != null) { voiceHb.cancel(); voiceHb = null; }
        try { if (recorder != null) { recorder.stop(); recorder.release(); } } catch (Exception ignored) {}
        try { if (player != null) { player.stop(); player.release(); } } catch (Exception ignored) {}
        recorder = null;
        player = null;
        new Thread(new Runnable() {
            public void run() {
                try {
                    if ("@me".equals(gid) && cid != null) {
                        try { Api.stopRinging(cid); } catch (Exception ignored) {}
                    }
                    if (mws != null) {
                        JSONObject vs = new JSONObject();
                        vs.put("op", 4);
                        JSONObject vd = new JSONObject();
                        vd.put("guild_id", gid == null || "@me".equals(gid) ? JSONObject.NULL : gid);
                        vd.put("channel_id", JSONObject.NULL);
                        vd.put("self_mute", false);
                        vd.put("self_deaf", false);
                        vs.put("d", vd);
                        mws.sendText(vs.toString());
                        App.log("Sent OP 4 leave");
                        try { Thread.sleep(150); } catch (Exception ignored) {}
                        mws.close();
                    }
                } catch (Exception ignored) {}
                if (vws != null) vws.close();
                if (usock != null) usock.close();
                VoiceNative.daveDestroy();
                VoiceNative.close();
            }
        }).start();
        postState(null);
    }

    private void startMainGateway() throws Exception {
        mainWs = new Ws("wss://gateway.discord.gg/?v=10&encoding=json", new Ws.Listener() {
            public void onText(String msg) {
                if (!active) return;
                try {
                    handleMain(new JSONObject(msg));
                } catch (Exception e) {
                    postError("Gateway parse: " + e.getMessage());
                }
            }

            public void onBinary(byte[] data) {}

            public void onClose(int code, String reason) {
                if (active) {
                    postError("Gateway closed (" + code + "): " + reason);
                    leave();
                }
            }
        });
        mainWs.connect();
    }

    private void handleMain(JSONObject p) throws Exception {
        int op = p.optInt("op", -1);
        if (!p.isNull("s")) mainSeq = p.optInt("s");
        if (op == 10) {
            long interval = p.getJSONObject("d").getLong("heartbeat_interval");
            mainHb = new Timer();
            mainHb.scheduleAtFixedRate(new TimerTask() {
                public void run() {
                    try {
                        JSONObject hb = new JSONObject();
                        hb.put("op", 1);
                        hb.put("d", mainSeq >= 0 ? mainSeq : JSONObject.NULL);
                        if (mainWs != null) mainWs.sendText(hb.toString());
                    } catch (Exception ignored) {}
                }
            }, interval / 2, interval);

            JSONObject props = new JSONObject();
            props.put("os", "Android");
            props.put("browser", "s1cord");
            props.put("device", "GT-I9000");

            JSONObject d = new JSONObject();
            d.put("token", Api.token);
            d.put("intents", 1 | (1 << 7));
            d.put("properties", props);

            JSONObject id = new JSONObject();
            id.put("op", 2);
            id.put("d", d);
            mainWs.sendText(id.toString());
        } else if (op == 0) {
            String t = p.optString("t", "");
            JSONObject d = p.optJSONObject("d");
            if ("READY".equals(t) && d != null) {
                JSONObject u = d.optJSONObject("user");
                if (u != null && u.has("id")) myUserId = u.getString("id");
                App.log("READY myUserId=" + myUserId + " sending OP 4");
                JSONObject vs = new JSONObject();
                vs.put("op", 4);
                JSONObject vd = new JSONObject();
                vd.put("guild_id", targetGuildId == null || "@me".equals(targetGuildId) ? JSONObject.NULL : targetGuildId);
                vd.put("channel_id", targetChannelId);
                vd.put("self_mute", muted);
                vd.put("self_deaf", deafened);
                vs.put("d", vd);
                mainWs.sendText(vs.toString());
            } else if ("VOICE_STATE_UPDATE".equals(t) && d != null) {
                App.log("VOICE_STATE_UPDATE uid=" + d.optString("user_id") + " sid=" + d.optString("session_id"));
                if (myUserId != null && myUserId.equals(d.optString("user_id"))) {
                    sessionId = d.optString("session_id", null);
                    maybeStartVoice();
                }
            } else if ("VOICE_SERVER_UPDATE".equals(t) && d != null) {
                App.log("VOICE_SERVER_UPDATE ep=" + d.optString("endpoint"));
                voiceToken = d.optString("token", null);
                voiceEndpoint = d.optString("endpoint", null);
                maybeStartVoice();
            }
        }
    }

    private synchronized void maybeStartVoice() {
        if (!active || voiceWs != null) return;
        if (sessionId == null || voiceToken == null || voiceEndpoint == null) return;
        final String ep = voiceEndpoint.replace(":443", "");
        new Thread(new Runnable() {
            public void run() {
                try {
                    startVoiceGateway(ep);
                } catch (Exception e) {
                    postError("Voice WS error: " + e.getMessage());
                    leave();
                }
            }
        }).start();
    }

    private void startVoiceGateway(String endpoint) throws Exception {
        App.log("Connecting Voice WS v8: " + endpoint);
        voiceWs = new Ws("wss://" + endpoint + "/?v=8", new Ws.Listener() {
            public void onText(String msg) {
                if (!active) return;
                try {
                    handleVoiceText(new JSONObject(msg));
                } catch (Exception e) {
                    postError("Voice parse: " + e.getMessage());
                }
            }

            public void onBinary(byte[] data) {
                if (!active) return;
                try {
                    handleVoiceBinary(data);
                } catch (Exception e) {
                    postError("Voice bin: " + e.getMessage());
                }
            }

            public void onClose(int code, String reason) {
                if (active) {
                    postError("Voice closed (" + code + "): " + reason);
                    leave();
                }
            }
        });
        voiceWs.connect();

        JSONObject id = new JSONObject();
        id.put("op", 0);
        JSONObject d = new JSONObject();
        d.put("server_id", targetGuildId == null || "@me".equals(targetGuildId) ? targetChannelId : targetGuildId);
        d.put("user_id", myUserId);
        d.put("session_id", sessionId);
        d.put("token", voiceToken);
        d.put("max_dave_protocol_version", 1);
        id.put("d", d);
        voiceWs.sendText(id.toString());
    }

    private void sendVoiceBinary(int op, byte[] payload) throws Exception {
        byte[] pkt = new byte[1 + (payload != null ? payload.length : 0)];
        pkt[0] = (byte) (op & 0xFF);
        if (payload != null && payload.length > 0) {
            System.arraycopy(payload, 0, pkt, 1, payload.length);
        }
        voiceWs.sendBinary(pkt);
    }

    private void sendKeyPackage() throws Exception {
        byte[] kp = VoiceNative.daveGetKeyPackage();
        if (kp != null) {
            App.log("Sending OP 26 MLS_KEY_PACKAGE len=" + kp.length);
            sendVoiceBinary(26, kp);
        }
    }

    private void sendReadyForTransition(int tid) throws Exception {
        App.log("Sending OP 23 READY_FOR_TRANSITION tid=" + tid);
        JSONObject o = new JSONObject();
        o.put("op", 23);
        JSONObject d = new JSONObject();
        d.put("transition_id", tid);
        o.put("d", d);
        voiceWs.sendText(o.toString());
    }

    private void executeTransition(int tid) {
        Integer ver = pendingTransitions.remove(tid);
        if (ver != null) {
            daveVersion = ver;
            App.log("Executing DAVE transition tid=" + tid + " ver=" + ver);
            VoiceNative.daveExecuteTransition(ver, ssrc);
        }
    }

    private void handleVoiceText(JSONObject p) throws Exception {
        int op = p.optInt("op", -1);
        JSONObject d = p.optJSONObject("d");
        if (op == 8 && d != null) { // Hello
            long interval = d.getLong("heartbeat_interval");
            voiceHb = new Timer();
            voiceHb.scheduleAtFixedRate(new TimerTask() {
                public void run() {
                    try {
                        JSONObject hb = new JSONObject();
                        hb.put("op", 3);
                        JSONObject hd = new JSONObject();
                        hd.put("t", System.currentTimeMillis());
                        hd.put("seq_ack", -1);
                        hb.put("d", hd);
                        if (voiceWs != null) voiceWs.sendText(hb.toString());
                    } catch (Exception ignored) {}
                }
            }, interval / 2, interval);
        } else if (op == 2 && d != null) { // Ready
            ssrc = d.getInt("ssrc");
            String ip = d.getString("ip");
            voicePort = d.getInt("port");
            App.log("Voice Ready ssrc=" + ssrc + " ip=" + ip + ":" + voicePort);
            voiceAddr = InetAddress.getByName(ip);
            udp = new DatagramSocket();

            byte[] req = new byte[74];
            req[0] = 0x00; req[1] = 0x01;
            req[2] = 0x00; req[3] = 70;
            req[4] = (byte) ((ssrc >> 24) & 0xFF);
            req[5] = (byte) ((ssrc >> 16) & 0xFF);
            req[6] = (byte) ((ssrc >> 8) & 0xFF);
            req[7] = (byte) (ssrc & 0xFF);
            udp.send(new DatagramPacket(req, req.length, voiceAddr, voicePort));

            byte[] resp = new byte[74];
            DatagramPacket rp = new DatagramPacket(resp, resp.length);
            udp.receive(rp);
            StringBuilder extIp = new StringBuilder();
            for (int i = 8; i < 72 && resp[i] != 0; i++) extIp.append((char) resp[i]);
            int extPort = ((resp[72] & 0xFF) << 8) | (resp[73] & 0xFF);
            App.log("UDP ext=" + extIp + ":" + extPort);

            JSONObject sel = new JSONObject();
            sel.put("op", 1);
            JSONObject sd = new JSONObject();
            sd.put("protocol", "udp");
            JSONObject data = new JSONObject();
            data.put("address", extIp.toString());
            data.put("port", extPort);
            data.put("mode", "aead_xchacha20_poly1305_rtpsize");
            sd.put("data", data);
            sel.put("d", sd);
            voiceWs.sendText(sel.toString());
        } else if (op == 4 && d != null) { // Session Description
            JSONArray sk = d.getJSONArray("secret_key");
            secretKey = new byte[sk.length()];
            for (int i = 0; i < sk.length(); i++) secretKey[i] = (byte) sk.getInt(i);
            int ver = d.optInt("dave_protocol_version", 0);
            App.log("Session Description dave_protocol_version=" + ver);
            daveVersion = ver;
            long gid = new BigInteger(targetChannelId).longValue();
            VoiceNative.daveInit(gid, myUserId, ver);
            if (ver > 0) sendKeyPackage();

            JSONObject sp = new JSONObject();
            sp.put("op", 5);
            JSONObject sd = new JSONObject();
            sd.put("speaking", 1);
            sd.put("delay", 0);
            sd.put("ssrc", ssrc);
            sp.put("d", sd);
            voiceWs.sendText(sp.toString());

            connectedAtMs = System.currentTimeMillis();
            postState(ver > 0 ? "In voice call (DAVE E2EE)" : "In voice call");
            startAudioLoops();
        } else if (op == 5 && d != null) { // Speaking
            stopRingback();
            if (d.has("user_id") && d.has("ssrc")) {
                String uid = d.getString("user_id");
                int uSsrc = d.getInt("ssrc");
                App.log("OP 5 Speaking uid=" + uid + " ssrc=" + uSsrc);
                ssrcToUser.put(uSsrc, uid);
                VoiceNative.daveAddUser(uid);
            }
        } else if (op == 11 && d != null) { // Clients Connect
            stopRingback();
            JSONArray uids = d.optJSONArray("user_ids");
            for (int i = 0; uids != null && i < uids.length(); i++) {
                VoiceNative.daveAddUser(uids.getString(i));
            }
        } else if (op == 13 && d != null) { // Client Disconnect
            String uid = d.optString("user_id", "");
            if (uid.length() > 0) VoiceNative.daveRemoveUser(uid);
        } else if (op == 21 && d != null) { // DAVE_PROTOCOL_PREPARE_TRANSITION
            int ver = d.getInt("protocol_version");
            int tid = d.getInt("transition_id");
            App.log("OP 21 PREPARE_TRANSITION ver=" + ver + " tid=" + tid);
            pendingTransitions.put(tid, ver);
            if (tid == 0) executeTransition(0);
            else sendReadyForTransition(tid);
        } else if (op == 22 && d != null) { // DAVE_PROTOCOL_EXECUTE_TRANSITION
            int tid = d.getInt("transition_id");
            executeTransition(tid);
        } else if (op == 24 && d != null) { // DAVE_PROTOCOL_PREPARE_EPOCH
            int ver = d.getInt("protocol_version");
            long epoch = d.getLong("epoch");
            App.log("OP 24 PREPARE_EPOCH ver=" + ver + " epoch=" + epoch);
            if (epoch == 1) {
                long gid = new BigInteger(targetChannelId).longValue();
                VoiceNative.daveInit(gid, myUserId, ver);
                sendKeyPackage();
            }
        }
    }

    private void handleVoiceBinary(byte[] data) throws Exception {
        if (data.length < 3) return;
        int op = data[2] & 0xFF;
        if (op == 25) { // MLS_EXTERNAL_SENDER_PACKAGE
            byte[] payload = new byte[data.length - 3];
            System.arraycopy(data, 3, payload, 0, payload.length);
            App.log("OP 25 EXTERNAL_SENDER len=" + payload.length);
            VoiceNative.daveSetExternalSender(payload);
        } else if (op == 27) { // MLS_PROPOSALS
            byte[] payload = new byte[data.length - 3];
            System.arraycopy(data, 3, payload, 0, payload.length);
            App.log("OP 27 MLS_PROPOSALS len=" + payload.length);
            byte[] cw = VoiceNative.daveProcessProposals(payload);
            if (cw != null && cw.length > 0) {
                App.log("Sending OP 28 MLS_COMMIT_WELCOME len=" + cw.length);
                sendVoiceBinary(28, cw);
            }
        } else if (op == 29 && data.length >= 5) { // MLS_ANNOUNCE_COMMIT_TRANSITION
            int tid = ((data[3] & 0xFF) << 8) | (data[4] & 0xFF);
            byte[] commit = new byte[data.length - 5];
            System.arraycopy(data, 5, commit, 0, commit.length);
            int rc = VoiceNative.daveProcessCommit(commit);
            App.log("OP 29 COMMIT tid=" + tid + " rc=" + rc);
            if (rc < 0) {
                sendInvalidCommitWelcome(tid);
            } else if (rc == 0) {
                pendingTransitions.put(tid, 1);
                if (tid == 0) executeTransition(0);
                else sendReadyForTransition(tid);
            }
        } else if (op == 30 && data.length >= 5) { // MLS_WELCOME
            int tid = ((data[3] & 0xFF) << 8) | (data[4] & 0xFF);
            byte[] welcome = new byte[data.length - 5];
            System.arraycopy(data, 5, welcome, 0, welcome.length);
            int rc = VoiceNative.daveProcessWelcome(welcome);
            App.log("OP 30 WELCOME tid=" + tid + " rc=" + rc);
            if (rc < 0) {
                sendInvalidCommitWelcome(tid);
            } else {
                pendingTransitions.put(tid, 1);
                if (tid == 0) executeTransition(0);
                else sendReadyForTransition(tid);
            }
        }
    }

    private void sendInvalidCommitWelcome(int tid) throws Exception {
        App.log("Sending OP 31 INVALID_COMMIT_WELCOME tid=" + tid);
        JSONObject o = new JSONObject();
        o.put("op", 31);
        JSONObject d = new JSONObject();
        d.put("transition_id", tid);
        o.put("d", d);
        voiceWs.sendText(o.toString());
        long gid = new BigInteger(targetChannelId).longValue();
        VoiceNative.daveInit(gid, myUserId, 1);
        sendKeyPackage();
    }

    private AudioRecord openRecorder() {
        int[] rates = {48000, 16000, 8000};
        int[] srcs = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION};
        for (int src : srcs) {
            for (int r : rates) {
                try {
                    int min = AudioRecord.getMinBufferSize(
                            r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    if (min <= 0) continue;
                    int frame = r / 50; // 20ms
                    AudioRecord ar = new AudioRecord(
                            src, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(min, frame * 4));
                    if (ar.getState() == AudioRecord.STATE_INITIALIZED) {
                        recRate = r;
                        recFrameSamples = frame;
                        App.log("AudioRecord OK rate=" + r + " src=" + src);
                        if (r != 48000) VoiceNative.init(r);
                        return ar;
                    }
                    ar.release();
                } catch (Exception ignored) {}
            }
        }
        App.log("AudioRecord init failed on all rates");
        return null;
    }

    private void startAudioLoops() {
        if (recorder != null || player != null) return;
        recorder = openRecorder();
        if (recorder != null) {
            try { recorder.startRecording(); } catch (Exception e) {
                App.log("startRecording failed: " + e.getMessage());
                recorder = null;
            }
        }

        try {
            int playMin = AudioTrack.getMinBufferSize(
                    48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            player = new AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(playMin, 960 * 8), AudioTrack.MODE_STREAM);
            if (player.getState() == AudioTrack.STATE_INITIALIZED) {
                player.play();
                App.log("AudioTrack OK 48000 stereo STREAM_MUSIC");
            } else {
                App.log("AudioTrack uninitialized");
                player.release();
                player = null;
            }
        } catch (Exception e) {
            App.log("AudioTrack err: " + e.getMessage());
            player = null;
        }

        new Thread(new Runnable() {
            public void run() {
                short[] pcm = new short[recFrameSamples];
                byte[] opus = new byte[1276];
                byte[] daveBuf = new byte[1400];
                byte[] pkt = new byte[12 + 1400 + 32];
                byte[] hdr = new byte[12];
                hdr[0] = (byte) 0x80;
                hdr[1] = (byte) 0x78;
                hdr[8] = (byte) ((ssrc >> 24) & 0xFF);
                hdr[9] = (byte) ((ssrc >> 16) & 0xFF);
                hdr[10] = (byte) ((ssrc >> 8) & 0xFF);
                hdr[11] = (byte) (ssrc & 0xFF);

                int seq = 0, ts = 0, counter = 1;
                while (active && recorder != null) {
                    int read = recorder.read(pcm, 0, recFrameSamples);
                    if (read <= 0 || muted) {
                        try { Thread.sleep(20); } catch (Exception ignored) {}
                        continue;
                    }
                    int olen = VoiceNative.encode(pcm, recFrameSamples, opus);
                    if (olen > 0) {
                        int dlen = VoiceNative.daveEncrypt(ssrc, opus, olen, daveBuf);
                        if (dlen > 0) {
                            hdr[2] = (byte) ((seq >> 8) & 0xFF);
                            hdr[3] = (byte) (seq & 0xFF);
                            hdr[4] = (byte) ((ts >> 24) & 0xFF);
                            hdr[5] = (byte) ((ts >> 16) & 0xFF);
                            hdr[6] = (byte) ((ts >> 8) & 0xFF);
                            hdr[7] = (byte) (ts & 0xFF);
                            int plen = VoiceNative.encryptAead(secretKey, hdr, 12, daveBuf, dlen, counter++, pkt);
                            if (plen > 0 && udp != null) {
                                try {
                                    udp.send(new DatagramPacket(pkt, plen, voiceAddr, voicePort));
                                } catch (Exception ignored) {}
                            }
                        }
                        seq++;
                        ts += 960;
                    }
                }
            }
        }).start();

        new Thread(new Runnable() {
            public void run() {
                byte[] buf = new byte[1500];
                byte[] decAead = new byte[1500];
                byte[] opus = new byte[1500];
                short[] pcm = new short[960 * 2];
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                int rxLog = 0;
                while (active && udp != null) {
                    try {
                        udp.receive(dp);
                        int len = dp.getLength();
                        if (len < 12 + 20 || deafened) continue;
                        if ((buf[0] & 0xC0) != 0x80) continue;
                        int pt = buf[1] & 0x7F;
                        if (pt == 72 || pt == 73 || pt == 74 || pt == 75 || pt == 76) continue;
                        int rSsrc = ((buf[8] & 0xFF) << 24) | ((buf[9] & 0xFF) << 16)
                                | ((buf[10] & 0xFF) << 8) | (buf[11] & 0xFF);
                        int cc = buf[0] & 0x0F;
                        int hdrLen = 12 + cc * 4;
                        boolean ext = (buf[0] & 0x10) != 0;
                        int extWords = 0;
                        if (ext && len >= hdrLen + 4) {
                            extWords = ((buf[hdrLen + 2] & 0xFF) << 8) | (buf[hdrLen + 3] & 0xFF);
                            hdrLen += 4;
                        }
                        int mlen = VoiceNative.decryptAead(secretKey, buf, len, hdrLen, decAead);
                        if (mlen > 0) {
                            int off = ext ? extWords * 4 : 0;
                            if (off < mlen) {
                                byte[] frame = decAead;
                                int flen = mlen - off;
                                if (off > 0) {
                                    frame = new byte[flen];
                                    System.arraycopy(decAead, off, frame, 0, flen);
                                }
                                String uid = ssrcToUser.get(rSsrc);
                                int olen = VoiceNative.daveDecrypt(uid != null ? uid : "", frame, flen, opus);
                                int samples = olen > 0 ? VoiceNative.decode(opus, olen, pcm) : -1;
                                if (rxLog < 5) {
                                    rxLog++;
                                    App.log("RX ssrc=" + rSsrc + " uid=" + uid + " mlen=" + mlen + " olen=" + olen + " samples=" + samples);
                                }
                                if (samples > 0 && player != null) {
                                    player.write(pcm, 0, samples * 2);
                                }
                            }
                        } else if (rxLog < 5) {
                            rxLog++;
                            App.log("RX decryptAead failed len=" + len + " hdrLen=" + hdrLen + " mlen=" + mlen);
                        }
                    } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private void postState(final String s) {
        currentState = s;
        Bg.post(new Runnable() {
            public void run() { if (cb != null) cb.onState(s); }
        });
    }

    private void postError(final String e) {
        App.log("ERR: " + e);
        Bg.post(new Runnable() {
            public void run() { if (cb != null) cb.onError(e); }
        });
    }
}
