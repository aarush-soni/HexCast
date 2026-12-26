package com.hexrush.hexcast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLSocketFactory;

/**
 * A small RTMP / RTMPS publisher. It takes already-encoded H.264 and AAC and
 * sends it to a live server (YouTube, Twitch, Kick, ...).
 *
 * Usage:
 *   RtmpPublisher p = new RtmpPublisher("rtmp://a.rtmp.youtube.com/live2", key);
 *   p.connect(width, height, fps, videoKbps);      // blocks, throws IOException
 *   p.setVideoConfig(spsAndPpsAnnexB);
 *   p.setAudioConfig(audioSpecificConfig);
 *   p.sendVideo(annexBFrame, ptsMs, isKeyFrame);
 *   p.sendAudio(rawAacFrame, ptsMs);
 *   p.close();
 */
public class RtmpPublisher {

    public interface Listener {
        void onDisconnected(String reason);
    }

    private static final int CHUNK_OUT = 4096;

    private static final int CSID_CONTROL = 2;
    private static final int CSID_COMMAND = 3;
    private static final int CSID_AUDIO = 4;
    private static final int CSID_DATA = 5;
    private static final int CSID_VIDEO = 6;

    private static final int MSG_SET_CHUNK = 1;
    private static final int MSG_ACK = 3;
    private static final int MSG_USER = 4;
    private static final int MSG_WINDOW = 5;
    private static final int MSG_AUDIO = 8;
    private static final int MSG_VIDEO = 9;
    private static final int MSG_DATA = 18;
    private static final int MSG_COMMAND3 = 17;
    private static final int MSG_COMMAND = 20;

    // If more than this is waiting to be sent, video frames are dropped.
    private static final long MAX_QUEUE_BYTES = 1_500_000L;

    private final boolean tls;
    private final String host;
    private final int port;
    private final String app;
    private final String streamKey;
    private final String tcUrl;

    private Listener listener;

    private Socket socket;
    private DataInputStream in;
    private OutputStream out;
    private final Object writeLock = new Object();

    private int chunkOut = 128;
    private int chunkIn = 128;
    private long bytesReceived = 0;
    private long lastAck = 0;
    private long windowAck = 2_500_000L;
    private int streamId = 0;

    private volatile boolean connected = false;
    private volatile boolean closed = false;

    private final Map<Integer, ChunkState> chunkStates = new HashMap<>();

    private final LinkedBlockingQueue<Outgoing> queue =
            new LinkedBlockingQueue<>();
    private final AtomicLong queuedBytes = new AtomicLong();
    private final AtomicLong sentBytes = new AtomicLong();
    private final AtomicLong droppedFrames = new AtomicLong();
    private final AtomicLong videoMsgs = new AtomicLong();
    private final AtomicLong audioMsgs = new AtomicLong();
    private final AtomicLong videoBytes = new AtomicLong();
    private volatile boolean dropUntilKey = false;

    private Thread readerThread;
    private Thread senderThread;

    private byte[] videoConfigTag;
    private byte[] audioConfigTag;

    private static class ChunkState {
        long timestamp;
        long delta;
        int length;
        int type;
        int streamId;
        boolean extended;
        byte[] buf;
        int received;
    }

    private static class Message {
        final int type;
        final byte[] payload;

        Message(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    private static class Outgoing {
        final int csid;
        final int type;
        final long timestamp;
        final byte[] payload;

        Outgoing(int csid, int type, long timestamp, byte[] payload) {
            this.csid = csid;
            this.type = type;
            this.timestamp = timestamp;
            this.payload = payload;
        }
    }

    private static class EcmaArray extends LinkedHashMap<String, Object> {
    }

    /**
     * @param serverUrl e.g. rtmp://a.rtmp.youtube.com/live2
     * @param streamKeyInput the stream key. If empty, the last part of
     *                       serverUrl is used as the key.
     */
    public RtmpPublisher(String serverUrl, String streamKeyInput) {
        String url = serverUrl == null ? "" : serverUrl.trim();
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) {
            throw new IllegalArgumentException(
                    "The address must start with rtmp:// or rtmps://");
        }
        String scheme = url.substring(0, schemeEnd).toLowerCase();
        if (!scheme.equals("rtmp") && !scheme.equals("rtmps")) {
            throw new IllegalArgumentException(
                    "The address must start with rtmp:// or rtmps://");
        }
        boolean useTls = scheme.equals("rtmps");

        String rest = url.substring(schemeEnd + 3);
        int slash = rest.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException(
                    "The address is missing the app name, for example " +
                            "rtmp://server/live2");
        }
        String hostPort = rest.substring(0, slash);
        String path = rest.substring(slash + 1);
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }

        String h = hostPort;
        int p = useTls ? 443 : 1935;
        int colon = hostPort.lastIndexOf(':');
        if (colon >= 0) {
            h = hostPort.substring(0, colon);
            try {
                p = Integer.parseInt(hostPort.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "The port in the address is not a number.");
            }
        }
        if (h.isEmpty()) {
            throw new IllegalArgumentException("The address has no server.");
        }

        String key = streamKeyInput == null ? "" : streamKeyInput.trim();
        String appName = path;
        if (key.isEmpty()) {
            int s2 = path.indexOf('/');
            if (s2 < 0) {
                throw new IllegalArgumentException("Enter the stream key.");
            }
            appName = path.substring(0, s2);
            key = path.substring(s2 + 1);
        }
        if (appName.isEmpty() || key.isEmpty()) {
            throw new IllegalArgumentException(
                    "The address or stream key is incomplete.");
        }

        this.tls = useTls;
        this.host = h;
        this.port = p;
        this.app = appName;
        this.streamKey = key;
        boolean defaultPort = (useTls && p == 443) || (!useTls && p == 1935);
        this.tcUrl = scheme + "://" + h + (defaultPort ? "" : ":" + p) +
                "/" + appName;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isConnected() {
        return connected && !closed;
    }

    public long sentBytes() {
        return sentBytes.get();
    }

    public long droppedFrames() {
        return droppedFrames.get();
    }

    // ------------------------------------------------------------------
    // Connecting
    // ------------------------------------------------------------------

    public void connect(int width, int height, int fps, int videoKbps)
            throws IOException {
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), 10_000);
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            if (tls) {
                s = ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(s, host, port, true);
            }
            s.setSoTimeout(10_000);
            socket = s;
            in = new DataInputStream(
                    new BufferedInputStream(s.getInputStream(), 16384));
            out = new BufferedOutputStream(s.getOutputStream(), 16384);

            handshake();

            writeMessage(CSID_CONTROL, MSG_SET_CHUNK, 0, 0,
                    int32(CHUNK_OUT));
            chunkOut = CHUNK_OUT;

            Map<String, Object> props = new LinkedHashMap<>();
            props.put("app", app);
            props.put("type", "nonprivate");
            props.put("flashVer", "FMLE/3.0 (compatible; HexCast)");
            props.put("tcUrl", tcUrl);
            sendCommand(0, "connect", 1.0, props);

            List<Object> reply = awaitResult(1.0);
            checkConnectReply(reply);

            sendCommand(0, "releaseStream", 2.0, null, streamKey);
            sendCommand(0, "FCPublish", 3.0, null, streamKey);
            sendCommand(0, "createStream", 4.0, (Object) null);

            List<Object> created = awaitResult(4.0);
            if (created.size() < 4 || !(created.get(3) instanceof Double)) {
                throw new IOException(
                        "The server did not open a stream.");
            }
            streamId = ((Double) created.get(3)).intValue();

            sendCommand(streamId, "publish", 0.0, null, streamKey, "live");
            awaitPublishStart();

            sendMetadata(width, height, fps, videoKbps);

            s.setSoTimeout(0);
            connected = true;

            readerThread = new Thread(this::readerLoop, "rtmp-reader");
            readerThread.setDaemon(true);
            readerThread.start();

            senderThread = new Thread(this::senderLoop, "rtmp-sender");
            senderThread.setDaemon(true);
            senderThread.start();
        } catch (IOException e) {
            closeQuietly();
            throw e;
        } catch (RuntimeException e) {
            closeQuietly();
            throw new IOException("RTMP error: " + e.getMessage(), e);
        }
    }

    private void handshake() throws IOException {
        byte[] c1 = new byte[1536];
        new SecureRandom().nextBytes(c1);
        for (int i = 0; i < 8; i++) {
            c1[i] = 0;
        }
        out.write(3);
        out.write(c1);
        out.flush();

        int s0 = in.read();
        if (s0 != 3) {
            throw new IOException("The server did not answer like an RTMP " +
                    "server (check the address and port).");
        }
        byte[] s1 = new byte[1536];
        in.readFully(s1);

        out.write(s1);
        out.flush();

        byte[] s2 = new byte[1536];
        in.readFully(s2);
    }

    private void checkConnectReply(List<Object> reply) throws IOException {
        for (Object o : reply) {
            if (o instanceof Map) {
                Object code = ((Map<?, ?>) o).get("code");
                if (code instanceof String) {
                    String c = (String) code;
                    if (c.startsWith("NetConnection.Connect.") &&
                            !c.equals("NetConnection.Connect.Success")) {
                        throw new IOException("The server refused the " +
                                "connection: " + c);
                    }
                }
            }
        }
    }

    private List<Object> awaitResult(double tx) throws IOException {
        while (true) {
            Message m = readMessage();
            List<Object> cmd = handleProtocol(m);
            if (cmd == null || cmd.size() < 2) {
                continue;
            }
            Object name = cmd.get(0);
            if ("_error".equals(name)) {
                throw new IOException("The server reported an error: " +
                        describe(cmd));
            }
            if ("onStatus".equals(name)) {
                checkStatus(cmd);
                continue;
            }
            if ("_result".equals(name) && cmd.get(1) instanceof Double &&
                    ((Double) cmd.get(1)) == tx) {
                return cmd;
            }
        }
    }

    private void awaitPublishStart() throws IOException {
        while (true) {
            Message m = readMessage();
            List<Object> cmd = handleProtocol(m);
            if (cmd == null || cmd.isEmpty()) {
                continue;
            }
            Object name = cmd.get(0);
            if ("_error".equals(name)) {
                throw new IOException("The server reported an error: " +
                        describe(cmd));
            }
            if ("onStatus".equals(name)) {
                String code = checkStatus(cmd);
                if ("NetStream.Publish.Start".equals(code)) {
                    return;
                }
            }
        }
    }

    // Returns the status code; throws if the server says it failed.
    private String checkStatus(List<Object> cmd) throws IOException {
        for (Object o : cmd) {
            if (o instanceof Map) {
                Map<?, ?> info = (Map<?, ?>) o;
                Object code = info.get("code");
                Object level = info.get("level");
                if (code instanceof String) {
                    String c = (String) code;
                    boolean bad = "error".equals(level) ||
                            c.contains("BadName") ||
                            c.contains("Failed") ||
                            c.contains("Rejected") ||
                            c.contains("Unauthorized");
                    if (bad) {
                        Object d = info.get("description");
                        throw new IOException("The server refused the " +
                                "stream: " + c +
                                (d instanceof String ? " (" + d + ")" : "") +
                                ". Check the stream key.");
                    }
                    return c;
                }
            }
        }
        return "";
    }

    private static String describe(List<Object> cmd) {
        StringBuilder sb = new StringBuilder();
        for (Object o : cmd) {
            if (o instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) o;
                if (m.get("code") != null) {
                    sb.append(m.get("code"));
                }
                if (m.get("description") != null) {
                    sb.append(" ").append(m.get("description"));
                }
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Sending media
    // ------------------------------------------------------------------

    private void sendMetadata(int width, int height, int fps, int videoKbps)
            throws IOException {
        EcmaArray meta = new EcmaArray();
        meta.put("duration", 0.0);
        meta.put("width", (double) width);
        meta.put("height", (double) height);
        meta.put("videodatarate", (double) videoKbps);
        meta.put("framerate", (double) fps);
        meta.put("videocodecid", 7.0);
        meta.put("audiodatarate", 128.0);
        meta.put("audiosamplerate", 44100.0);
        meta.put("audiosamplesize", 16.0);
        meta.put("stereo", Boolean.TRUE);
        meta.put("audiocodecid", 10.0);
        meta.put("encoder", "HexCast");

        ByteArrayOutputStream o = new ByteArrayOutputStream();
        amfWrite(o, "@setDataFrame");
        amfWrite(o, "onMetaData");
        amfWrite(o, meta);
        writeMessage(CSID_DATA, MSG_DATA, streamId, 0, o.toByteArray());
    }

    /**
     * H.264 parameter sets in Annex-B form (with 00 00 00 01 start codes).
     * Pass SPS and PPS together or one after the other joined.
     */
    public void setVideoConfig(byte[] annexB) {
        byte[] sps = null;
        byte[] pps = null;
        for (byte[] nal : splitAnnexB(annexB)) {
            if (nal.length == 0) {
                continue;
            }
            int type = nal[0] & 0x1F;
            if (type == 7 && sps == null) {
                sps = nal;
            } else if (type == 8 && pps == null) {
                pps = nal;
            }
        }
        if (sps == null || pps == null || sps.length < 4) {
            throw new IllegalArgumentException(
                    "Video configuration is missing SPS or PPS.");
        }

        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x17);
        o.write(0x00);
        o.write(0);
        o.write(0);
        o.write(0);
        o.write(1);
        o.write(sps[1]);
        o.write(sps[2]);
        o.write(sps[3]);
        o.write(0xFF);
        o.write(0xE1);
        o.write(sps.length >> 8);
        o.write(sps.length);
        o.write(sps, 0, sps.length);
        o.write(1);
        o.write(pps.length >> 8);
        o.write(pps.length);
        o.write(pps, 0, pps.length);
        videoConfigTag = o.toByteArray();
        enqueue(new Outgoing(CSID_VIDEO, MSG_VIDEO, 0, videoConfigTag), false);
    }

    /** AAC AudioSpecificConfig (2 bytes for AAC-LC). */
    public void setAudioConfig(byte[] asc) {
        byte[] tag = new byte[2 + asc.length];
        tag[0] = (byte) 0xAF;
        tag[1] = 0x00;
        System.arraycopy(asc, 0, tag, 2, asc.length);
        audioConfigTag = tag;
        enqueue(new Outgoing(CSID_AUDIO, MSG_AUDIO, 0, tag), false);
    }

    /** One H.264 access unit in Annex-B form. */
    public void sendVideo(byte[] annexB, long ptsMs, boolean keyFrame) {
        if (closed) {
            return;
        }
        if (keyFrame) {
            dropUntilKey = false;
        } else if (dropUntilKey) {
            droppedFrames.incrementAndGet();
            return;
        } else if (queuedBytes.get() > MAX_QUEUE_BYTES) {
            dropUntilKey = true;
            droppedFrames.incrementAndGet();
            return;
        }

        ByteArrayOutputStream o = new ByteArrayOutputStream(
                annexB.length + 16);
        o.write(keyFrame ? 0x17 : 0x27);
        o.write(0x01);
        o.write(0);
        o.write(0);
        o.write(0);
        for (byte[] nal : splitAnnexB(annexB)) {
            if (nal.length == 0) {
                continue;
            }
            int type = nal[0] & 0x1F;
            if (type == 7 || type == 8 || type == 9) {
                continue;
            }
            o.write(nal.length >> 24);
            o.write(nal.length >> 16);
            o.write(nal.length >> 8);
            o.write(nal.length);
            o.write(nal, 0, nal.length);
        }
        enqueue(new Outgoing(CSID_VIDEO, MSG_VIDEO, ptsMs, o.toByteArray()),
                true);
    }

    /** One raw AAC frame (no ADTS header). */
    public void sendAudio(byte[] raw, long ptsMs) {
        if (closed) {
            return;
        }
        byte[] tag = new byte[2 + raw.length];
        tag[0] = (byte) 0xAF;
        tag[1] = 0x01;
        System.arraycopy(raw, 0, tag, 2, raw.length);
        enqueue(new Outgoing(CSID_AUDIO, MSG_AUDIO, ptsMs, tag), false);
    }

    private void enqueue(Outgoing o, boolean droppable) {
        queuedBytes.addAndGet(o.payload.length);
        queue.add(o);
    }

    private void senderLoop() {
        while (!closed) {
            Outgoing o;
            try {
                o = queue.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (o == null) {
                continue;
            }
            queuedBytes.addAndGet(-o.payload.length);
            try {
                writeMessage(o.csid, o.type, streamId, o.timestamp,
                        o.payload);
                sentBytes.addAndGet(o.payload.length);
                if (o.type == MSG_VIDEO) {
                    videoMsgs.incrementAndGet();
                    videoBytes.addAndGet(o.payload.length);
                } else if (o.type == MSG_AUDIO) {
                    audioMsgs.incrementAndGet();
                }
            } catch (IOException e) {
                fail("Connection lost: " + e.getMessage());
                return;
            }
        }
    }

    private volatile String lastServerNote = "";
    private volatile long startedNs = 0L;

    private void readerLoop() {
        startedNs = System.nanoTime();
        try {
            while (!closed) {
                Message m = readMessage();
                List<Object> cmd = handleProtocol(m);
                if (cmd != null && !cmd.isEmpty()) {
                    Object name = cmd.get(0);
                    if ("_error".equals(name)) {
                        lastServerNote = describe(cmd);
                        fail("The server reported an error: " +
                                lastServerNote);
                        return;
                    }
                    if ("onStatus".equals(name)) {
                        String d = describe(cmd);
                        if (!d.isEmpty()) {
                            lastServerNote = d;
                        }
                        try {
                            checkStatus(cmd);
                        } catch (IOException bad) {
                            fail(bad.getMessage());
                            return;
                        }
                    }
                }
            }
        } catch (IOException e) {
            long secs = (System.nanoTime() - startedNs) / 1_000_000_000L;
            fail("Connection closed by the server after " + secs +
                    "s (sent " + (sentBytes.get() / 1024) + " KB; video " +
                    videoMsgs.get() + " msgs/" + (videoBytes.get() / 1024) +
                    " KB, audio " + audioMsgs.get() + " msgs" +
                    (lastServerNote.isEmpty() ? "" :
                            "; server said: " + lastServerNote) + ").");
        } catch (RuntimeException e) {
            fail("Connection error: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Closing
    // ------------------------------------------------------------------

    public void close() {
        if (closed) {
            return;
        }
        // Give queued data a moment to leave before saying goodbye.
        long end = System.nanoTime() + 1_000_000_000L;
        while (!queue.isEmpty() && System.nanoTime() < end && connected) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                break;
            }
        }
        boolean wasConnected = connected;
        closed = true;
        connected = false;
        if (wasConnected) {
            try {
                sendCommand(0, "FCUnpublish", 5.0, null, streamKey);
                sendCommand(0, "deleteStream", 6.0, null,
                        (double) streamId);
            } catch (IOException e) {
                // ignore
            }
        }
        closeQuietly();
    }

    private void fail(String reason) {
        if (closed) {
            return;
        }
        closed = true;
        connected = false;
        closeQuietly();
        Listener l = listener;
        if (l != null) {
            l.onDisconnected(reason);
        }
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException e) {
            // ignore
        }
    }

    // ------------------------------------------------------------------
    // Chunk stream: writing
    // ------------------------------------------------------------------

    private static byte[] int32(int v) {
        return new byte[]{
                (byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v
        };
    }

    private void writeBasicHeader(int fmt, int csid) throws IOException {
        out.write((fmt << 6) | csid);
    }

    private void writeMessage(int csid, int type, int msgStreamId,
                              long timestamp, byte[] payload)
            throws IOException {
        synchronized (writeLock) {
            int len = payload.length;
            long ts = timestamp & 0xFFFFFFFFL;
            boolean ext = ts >= 0xFFFFFFL;
            int offset = 0;
            boolean first = true;

            while (first || offset < len) {
                if (first) {
                    writeBasicHeader(0, csid);
                    int tsField = ext ? 0xFFFFFF : (int) ts;
                    out.write((tsField >> 16) & 0xFF);
                    out.write((tsField >> 8) & 0xFF);
                    out.write(tsField & 0xFF);
                    out.write((len >> 16) & 0xFF);
                    out.write((len >> 8) & 0xFF);
                    out.write(len & 0xFF);
                    out.write(type);
                    out.write(msgStreamId & 0xFF);
                    out.write((msgStreamId >> 8) & 0xFF);
                    out.write((msgStreamId >> 16) & 0xFF);
                    out.write((msgStreamId >> 24) & 0xFF);
                    if (ext) {
                        out.write(int32((int) ts));
                    }
                    first = false;
                } else {
                    writeBasicHeader(3, csid);
                    if (ext) {
                        out.write(int32((int) ts));
                    }
                }
                int n = Math.min(chunkOut, len - offset);
                if (n > 0) {
                    out.write(payload, offset, n);
                }
                offset += n;
            }
            out.flush();
        }
    }

    private void sendCommand(int msgStreamId, String name, double tx,
                             Object... args) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        amfWrite(o, name);
        amfWrite(o, tx);
        for (Object a : args) {
            amfWrite(o, a);
        }
        writeMessage(CSID_COMMAND, MSG_COMMAND, msgStreamId, 0,
                o.toByteArray());
    }

    // ------------------------------------------------------------------
    // Chunk stream: reading
    // ------------------------------------------------------------------

    private int readByte() throws IOException {
        int b = in.readUnsignedByte();
        bytesReceived++;
        return b;
    }

    private int readInt24() throws IOException {
        int v = (readByte() << 16) | (readByte() << 8) | readByte();
        return v;
    }

    private Message readMessage() throws IOException {
        while (true) {
            int b = readByte();
            int fmt = b >> 6;
            int csid = b & 0x3F;
            if (csid == 0) {
                csid = readByte() + 64;
            } else if (csid == 1) {
                int lo = readByte();
                int hi = readByte();
                csid = (hi << 8) + lo + 64;
            }

            ChunkState st = chunkStates.get(csid);
            if (st == null) {
                st = new ChunkState();
                chunkStates.put(csid, st);
            }

            long tsField = 0;
            if (fmt <= 2) {
                tsField = readInt24();
            }
            if (fmt <= 1) {
                st.length = readInt24();
                st.type = readByte();
            }
            if (fmt == 0) {
                int s0 = readByte();
                int s1 = readByte();
                int s2 = readByte();
                int s3 = readByte();
                st.streamId = s0 | (s1 << 8) | (s2 << 16) | (s3 << 24);
            }

            boolean startOfMessage = st.buf == null;

            if (fmt <= 2) {
                st.extended = tsField == 0xFFFFFFL;
            }
            long ts = tsField;
            if (st.extended) {
                int e0 = readByte();
                int e1 = readByte();
                int e2 = readByte();
                int e3 = readByte();
                ts = ((long) e0 << 24) | (e1 << 16) | (e2 << 8) | e3;
            }

            if (startOfMessage) {
                if (fmt == 0) {
                    st.timestamp = ts;
                    st.delta = 0;
                } else if (fmt == 1 || fmt == 2) {
                    st.delta = ts;
                    st.timestamp += ts;
                } else {
                    st.timestamp += st.delta;
                }
                st.buf = new byte[st.length];
                st.received = 0;
            }

            int toRead = Math.min(chunkIn, st.length - st.received);
            if (toRead > 0) {
                in.readFully(st.buf, st.received, toRead);
                bytesReceived += toRead;
                st.received += toRead;
            }

            if (st.received >= st.length) {
                Message m = new Message(st.type, st.buf);
                st.buf = null;
                st.received = 0;
                return m;
            }
        }
    }

    // Handles protocol messages. Returns the decoded command for AMF
    // commands, otherwise null.
    private List<Object> handleProtocol(Message m) throws IOException {
        List<Object> result = null;
        switch (m.type) {
            case MSG_SET_CHUNK:
                if (m.payload.length >= 4) {
                    chunkIn = ByteBuffer.wrap(m.payload).getInt() & 0x7FFFFFFF;
                }
                break;
            case MSG_WINDOW:
                if (m.payload.length >= 4) {
                    windowAck = ByteBuffer.wrap(m.payload).getInt() &
                            0xFFFFFFFFL;
                }
                break;
            case MSG_USER:
                if (m.payload.length >= 6) {
                    int ev = ((m.payload[0] & 0xFF) << 8) |
                            (m.payload[1] & 0xFF);
                    if (ev == 6) {
                        byte[] pong = new byte[6];
                        pong[1] = 7;
                        System.arraycopy(m.payload, 2, pong, 2, 4);
                        writeMessage(CSID_CONTROL, MSG_USER, 0, 0, pong);
                    }
                }
                break;
            case MSG_COMMAND:
                result = parseCommand(m.payload, false);
                break;
            case MSG_COMMAND3:
                result = parseCommand(m.payload, true);
                break;
            default:
                break;
        }

        if (windowAck > 0 && bytesReceived - lastAck >= windowAck) {
            lastAck = bytesReceived;
            writeMessage(CSID_CONTROL, MSG_ACK, 0, 0,
                    int32((int) (bytesReceived & 0xFFFFFFFFL)));
        }
        return result;
    }

    // ------------------------------------------------------------------
    // AMF0
    // ------------------------------------------------------------------

    private static void writeShort(ByteArrayOutputStream o, int v) {
        o.write((v >> 8) & 0xFF);
        o.write(v & 0xFF);
    }

    private static void writeString(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        writeShort(o, b.length);
        o.write(b, 0, b.length);
    }

    private static void writeProps(ByteArrayOutputStream o,
                                   Map<String, Object> map) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            writeString(o, e.getKey());
            amfWrite(o, e.getValue());
        }
        o.write(0);
        o.write(0);
        o.write(0x09);
    }

    @SuppressWarnings("unchecked")
    private static void amfWrite(ByteArrayOutputStream o, Object v) {
        if (v == null) {
            o.write(0x05);
        } else if (v instanceof String) {
            o.write(0x02);
            writeString(o, (String) v);
        } else if (v instanceof Number) {
            o.write(0x00);
            long bits = Double.doubleToLongBits(((Number) v).doubleValue());
            for (int i = 7; i >= 0; i--) {
                o.write((int) ((bits >> (i * 8)) & 0xFF));
            }
        } else if (v instanceof Boolean) {
            o.write(0x01);
            o.write(((Boolean) v) ? 1 : 0);
        } else if (v instanceof EcmaArray) {
            Map<String, Object> map = (Map<String, Object>) v;
            o.write(0x08);
            o.write(map.size() >> 24);
            o.write(map.size() >> 16);
            o.write(map.size() >> 8);
            o.write(map.size());
            writeProps(o, map);
        } else if (v instanceof Map) {
            o.write(0x03);
            writeProps(o, (Map<String, Object>) v);
        } else {
            throw new IllegalArgumentException(
                    "Unsupported AMF value: " + v.getClass());
        }
    }

    private static List<Object> parseCommand(byte[] payload, boolean amf3) {
        try {
            ByteBuffer b = ByteBuffer.wrap(payload);
            if (amf3 && b.remaining() > 0) {
                b.get();
            }
            List<Object> list = new ArrayList<>();
            while (b.remaining() > 0) {
                list.add(amfRead(b));
            }
            return list;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String readUtf(ByteBuffer b, int len) {
        byte[] d = new byte[len];
        b.get(d);
        return new String(d, StandardCharsets.UTF_8);
    }

    private static void readProps(ByteBuffer b, Map<String, Object> m) {
        while (b.remaining() >= 3) {
            int len = b.getShort() & 0xFFFF;
            if (len == 0 && (b.get(b.position()) & 0xFF) == 0x09) {
                b.get();
                return;
            }
            String key = readUtf(b, len);
            m.put(key, amfRead(b));
        }
    }

    private static Object amfRead(ByteBuffer b) {
        int t = b.get() & 0xFF;
        switch (t) {
            case 0x00:
                return b.getDouble();
            case 0x01:
                return b.get() != 0;
            case 0x02:
                return readUtf(b, b.getShort() & 0xFFFF);
            case 0x03: {
                Map<String, Object> m = new LinkedHashMap<>();
                readProps(b, m);
                return m;
            }
            case 0x05:
            case 0x06:
                return null;
            case 0x08: {
                b.getInt();
                Map<String, Object> m = new LinkedHashMap<>();
                readProps(b, m);
                return m;
            }
            case 0x0A: {
                int n = b.getInt();
                List<Object> l = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    l.add(amfRead(b));
                }
                return l;
            }
            case 0x0B:
                b.getDouble();
                b.getShort();
                return null;
            case 0x0C:
                return readUtf(b, b.getInt());
            default:
                throw new IllegalStateException("Unsupported AMF type " + t);
        }
    }

    // ------------------------------------------------------------------
    // H.264 helpers
    // ------------------------------------------------------------------

    /** Splits an Annex-B byte stream into NAL units (without start codes). */
    static List<byte[]> splitAnnexB(byte[] data) {
        List<byte[]> nals = new ArrayList<>();
        int n = data.length;
        int i = 0;
        int start = -1;
        while (i + 2 < n) {
            if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {
                if (start >= 0) {
                    int end = i;
                    while (end > start && data[end - 1] == 0) {
                        end--;
                    }
                    byte[] nal = new byte[end - start];
                    System.arraycopy(data, start, nal, 0, nal.length);
                    nals.add(nal);
                }
                start = i + 3;
                i += 3;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < n) {
            byte[] nal = new byte[n - start];
            System.arraycopy(data, start, nal, 0, nal.length);
            nals.add(nal);
        }
        return nals;
    }
}
