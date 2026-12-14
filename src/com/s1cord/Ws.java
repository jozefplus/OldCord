package com.s1cord;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.security.SecureRandom;

import javax.net.ssl.SSLSocket;

/** Minimal RFC 6455 WebSocket client over Conscrypt TLS. */
public class Ws {
    public interface Listener {
        void onText(String msg);
        void onBinary(byte[] data);
        void onClose(int code, String reason);
    }

    private final URI uri;
    private final Listener listener;
    private SSLSocket sock;
    private InputStream in;
    private OutputStream out;
    private volatile boolean closed;
    private final SecureRandom rng = new SecureRandom();

    public Ws(String url, Listener listener) {
        this.uri = URI.create(url);
        this.listener = listener;
    }

    public void connect() throws Exception {
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String path = (uri.getRawPath() == null || uri.getRawPath().length() == 0) ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();

        sock = (SSLSocket) Tls.factory().createSocket(host, port);
        sock.setSoTimeout(0);
        sock.startHandshake();
        in = sock.getInputStream();
        out = sock.getOutputStream();

        byte[] keyBytes = new byte[16];
        rng.nextBytes(keyBytes);
        String key = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: " + Api.UA + "\r\n\r\n";
        out.write(req.getBytes("UTF-8"));
        out.flush();

        StringBuilder hdr = new StringBuilder();
        int c, match = 0;
        while ((c = in.read()) != -1) {
            hdr.append((char) c);
            if ((match == 0 || match == 2) && c == '\r') match++;
            else if ((match == 1 || match == 3) && c == '\n') match++;
            else match = 0;
            if (match == 4) break;
        }
        String h = hdr.toString();
        if (!h.startsWith("HTTP/1.1 101")) {
            throw new IOException("WS handshake failed: " + h.split("\r\n")[0]);
        }

        new Thread(new Runnable() {
            public void run() {
                readLoop();
            }
        }).start();
    }

    private void readLoop() {
        ByteArrayOutputStream frag = new ByteArrayOutputStream();
        int fragOpcode = -1;
        try {
            while (!closed) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.read();
                if (b1 < 0) break;

                boolean fin = (b0 & 0x80) != 0;
                int op = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = ((readByte() & 0xFF) << 8) | (readByte() & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | (readByte() & 0xFF);
                }
                byte[] mask = null;
                if (masked) {
                    mask = new byte[4];
                    readFully(mask, 4);
                }
                if (len > 131072) {
                    // Stream-skip oversized frames (e.g. multi-MB READY) to prevent OOM on 512MB devices
                    int headLen = (int) Math.min(512, len);
                    byte[] head = new byte[headLen];
                    readFully(head, headLen);
                    skipFully(len - headLen);
                    String headStr = new String(head, "UTF-8");
                    App.log("WS skipped large frame len=" + len + " head=" + headStr.substring(0, Math.min(80, headStr.length())));
                    if (headStr.contains("\"READY\"")) {
                        listener.onText("{\"op\":0,\"t\":\"READY\",\"d\":{}}");
                    }
                    continue;
                }
                byte[] payload = new byte[(int) len];
                readFully(payload, (int) len);
                if (masked) {
                    for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                }

                if (op == 0x8) { // Close
                    int code = payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 1000;
                    String reason = payload.length > 2 ? new String(payload, 2, payload.length - 2, "UTF-8") : "";
                    close();
                    listener.onClose(code, reason);
                    return;
                } else if (op == 0x9) { // Ping -> Pong
                    sendFrame(0xA, payload);
                } else if (op == 0xA) { // Pong
                    // ignore
                } else {
                    if (op != 0) fragOpcode = op;
                    frag.write(payload);
                    if (fin) {
                        byte[] full = frag.toByteArray();
                        frag.reset();
                        if (fragOpcode == 0x1) {
                            listener.onText(new String(full, "UTF-8"));
                        } else if (fragOpcode == 0x2) {
                            listener.onBinary(full);
                        }
                        fragOpcode = -1;
                    }
                }
            }
        } catch (Exception e) {
            if (!closed) {
                close();
                listener.onClose(-1, String.valueOf(e.getMessage()));
            }
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private void readFully(byte[] dst, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(dst, off, len - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private void skipFully(long len) throws IOException {
        byte[] tmp = new byte[8192];
        long left = len;
        while (left > 0) {
            int n = in.read(tmp, 0, (int) Math.min(tmp.length, left));
            if (n < 0) throw new EOFException();
            left -= n;
        }
    }

    public synchronized void sendText(String text) throws IOException {
        sendFrame(0x1, text.getBytes("UTF-8"));
    }

    public synchronized void sendBinary(byte[] data) throws IOException {
        sendFrame(0x2, data);
    }

    private synchronized void sendFrame(int op, byte[] data) throws IOException {
        if (closed || out == null) return;
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(0x80 | op);
        int len = data.length;
        if (len < 126) {
            bo.write(0x80 | len);
        } else if (len < 65536) {
            bo.write(0x80 | 126);
            bo.write((len >> 8) & 0xFF);
            bo.write(len & 0xFF);
        } else {
            bo.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) bo.write((int) ((len >> (8 * i)) & 0xFF));
        }
        byte[] mask = new byte[4];
        rng.nextBytes(mask);
        bo.write(mask);
        for (int i = 0; i < len; i++) bo.write(data[i] ^ mask[i & 3]);
        out.write(bo.toByteArray());
        out.flush();
    }

    public void close() {
        closed = true;
        try {
            if (sock != null) sock.close();
        } catch (Exception ignored) {
        }
    }
}
