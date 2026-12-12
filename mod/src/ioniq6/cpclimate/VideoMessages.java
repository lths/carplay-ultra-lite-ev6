package ioniq6.cpclimate;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CarPlay video, stage 2: the phone's playback messages. The native /command hook (hooks.c
 * cpc_command_hook) answers them 200 instead of DiPO's 451 and passes each one here as a datagram
 * on 127.0.0.1:PORT: "CPV1", the X-Apple-StreamID (8 bytes, big-endian), the request body. The body
 * is a plist {params: {data: bplist(message)}}; the message is what DiPlay's VideoInCar reads
 * (type insertPlayQueueItem, setRate, seek, stop, getProperty, ...). Content URLs are cut to their
 * host in the log: they can carry tokens.
 *
 * Stage 3: requests (kind=request: playbackInfo, seek, property) are answered the way DiPlay's
 * VideoInCar answers them (from Apple's AirPlay web app), with no player yet: playbackInfo says
 * "loading". Each answer goes to the native sender (hooks.c video_sender) as a datagram on
 * 127.0.0.1:OUT_PORT: "CPV2", the stream id (8 bytes, big-endian), the body {params: {data: bplist}}.
 */
final class VideoMessages extends Thread {
    static final int PORT = 7136, OUT_PORT = 7137;
    static final int MAX_SHOWN = 600;

    final VsChannel.Log out;
    int count, answered;
    /** the uuid of the item the phone queued last (insertPlayQueueItem) */
    Object itemUuid;
    DatagramSocket answers;

    VideoMessages(VsChannel.Log out) {
        super("cp-climate-video-messages");
        this.out = out;
        setDaemon(true);
        instance = this;
    }

    // ---- the video engine (tools/video, merged into hooks.jar by build.sh; absent in a plain build) ----

    static volatile VideoMessages instance;
    static volatile Method engineMessage, engineShow;
    static volatile Method engineStop, engineSession;
    static volatile long session;

    /** loads the engine if this build has it: Video.init(context); false if not */
    static boolean startEngine(Object context) {
        try {
            Class<?> v = Class.forName("ioniq6.cpclimate.video.Video", true, VideoMessages.class.getClassLoader());
            v.getMethod("init", android.content.Context.class).invoke(null, context);
            engineMessage = v.getMethod("onMessage", long.class, long.class, Map.class);
            engineShow = v.getMethod("onShowRequested", long.class);
            engineStop = v.getMethod("onParkLost", String.class);
            engineSession = v.getMethod("onSession", long.class);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        } catch (Throwable t) {
            VsChannel.Log o = instance != null ? instance.out : null;
            if (o != null) o.log("VIDEO engine not started: " + t);
            return false;
        }
    }

    /** Block new work until the player's main-thread transition has been enqueued. */
    static void sessionChanged(long next) {
        session = 0;
        VideoMessages v = instance;
        if (v != null) {
            v.outbox.clear();
            v.itemUuid = null;
        }
        try {
            if (engineSession == null) return;
            engineSession.invoke(null, next);
            session = next;
        } catch (Throwable t) {
            VideoUi.enabled = false;
            stopEngine("CarPlay session change failed");
            engineLog("session change failed: " + t.getClass().getSimpleName());
        }
    }

    /** the engine's answer or notification to the phone */
    static void engineSend(long owner, long sid, Map<String, Object> message) {
        VideoMessages v = instance;
        if (v != null) v.sendAnswer(owner, sid, message);
    }

    static void engineLog(String m) {
        VideoMessages v = instance;
        if (v != null) v.out.log("VIDEO " + m);
    }

    static void stopEngine(String reason) {
        try { if (engineStop != null) engineStop.invoke(null, reason); }
        catch (Throwable t) { engineLog("player stop failed: " + t.getClass().getSimpleName()); }
    }

    @Override
    public void run() {
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
            out.log("VIDEO playback messages listening on 127.0.0.1:" + PORT + " (experiment)");
            byte[] buf = new byte[65536];
            while (true) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                long owner = session;
                if (owner == 0) continue;
                try {
                    int n = p.getLength();
                    ++count;
                    Map<?, ?> m = message(buf, n);
                    // playbackInfo comes every second: logged for the first few, then every 30th
                    boolean info = m != null && "playbackInfo".equals(m.get("type"));
                    if (!info || count < 10 || count % 30 == 0) out.log("VIDEO message " + count + " stream=" + sid(buf) + " bytes=" + n + " " + summary(m));
                    if (m != null) {
                        Method e = engineMessage;
                        if (e != null) e.invoke(null, owner, sid(buf), m);
                        else answer(owner, sid(buf), m);
                    }
                } catch (Exception e) {
                    out.log("VIDEO message " + count + " not read: " + e.getClass().getSimpleName());
                }
            }
        } catch (Throwable t) {
            out.log("VIDEO playback messages listener stopped: " + t.getClass().getSimpleName());
        }
    }

    static long sid(byte[] b) {
        long sid = 0;
        for (int i = 4; i < 12; i++) sid = sid << 8 | (b[i] & 0xff);
        return sid;
    }

    /** the phone's message in a datagram from the native hook, or null */
    static Map<?, ?> message(byte[] b, int n) {
        if (n < 12 || b[0] != 'C' || b[1] != 'P' || b[2] != 'V' || b[3] != '1') return null;
        byte[] body = new byte[n - 12];
        System.arraycopy(b, 12, body, 0, body.length);
        Object outer = Bplist.decode(body);
        Object data = outer instanceof Map ? ((Map<?, ?>) outer).get("params") : null;
        data = data instanceof Map ? ((Map<?, ?>) data).get("data") : null;
        if (!(data instanceof byte[])) return null;
        Object m = Bplist.decode((byte[]) data);
        return m instanceof Map ? (Map<?, ?>) m : null;
    }

    /** answers the phone's requests (and remembers its item) */
    void answer(long owner, long sid, Map<?, ?> m) {
        Object type = m.get("type");
        if ("insertPlayQueueItem".equals(type) && m.get("item") instanceof Map) itemUuid = ((Map<?, ?>) m.get("item")).get("uuid");
        Map<String, Object> reply = reply(m, itemUuid);
        if (reply == null) return;
        sendAnswer(owner, sid, reply);
    }

    /**
     * One message to the phone through the native sender. Queued and sent from a thread of its own: the engine
     * answers from the main thread (ExoPlayer's looper), where Android refuses sockets
     * (NetworkOnMainThreadException, 2026-11-10).
     */
    void sendAnswer(long owner, long sid, Map<String, Object> reply) {
        if (owner == 0 || owner != session) return;
        synchronized (outbox) {
            if (sender == null) {
                sender = new Thread("cp-climate-video-answers") {
                    @Override
                    public void run() {
                        while (true) {
                            Object[] next;
                            try {
                                next = outbox.take();
                            } catch (InterruptedException e) {
                                return;
                            }
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m = (Map<String, Object>) next[1];
                            if ((Long) next[2] == session) sendNow((Long) next[0], m);
                        }
                    }
                };
                sender.setDaemon(true);
                sender.start();
            }
        }
        if (!outbox.offer(new Object[] { sid, reply, owner })) out.log("VIDEO answer dropped, queue full");
    }

    final java.util.concurrent.LinkedBlockingQueue<Object[]> outbox = new java.util.concurrent.LinkedBlockingQueue<Object[]>(256);
    Thread sender;

    private void sendNow(long sid, Map<String, Object> reply) {
        try {
            if (answers == null) answers = new DatagramSocket();
            byte[] d = datagram(sid, reply);
            answers.send(new DatagramPacket(d, d.length, InetAddress.getByName("127.0.0.1"), OUT_PORT));
            if (++answered <= 10 || answered % 30 == 0) out.log("VIDEO answer " + answered + " stream=" + sid + " " + summary(reply));
        } catch (Exception e) {
            out.log("VIDEO answer not sent: " + e.getClass().getSimpleName());
        }
    }

    /** "CPV2", the stream id, the event-channel body {params: {data: bplist(answer)}} */
    static byte[] datagram(long sid, Map<String, Object> answer) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("data", Bplist.encode(answer));
        Map<String, Object> outer = new LinkedHashMap<String, Object>();
        outer.put("params", params);
        byte[] body = Bplist.encode(outer);
        byte[] d = new byte[12 + body.length];
        d[0] = 'C'; d[1] = 'P'; d[2] = 'V'; d[3] = '2';
        for (int i = 0; i < 8; i++) d[4 + i] = (byte) (sid >>> (56 - 8 * i));
        System.arraycopy(body, 0, d, 12, body.length);
        return d;
    }

    /**
     * The answer to a request (DiPlay VideoInCar playbackInfoResponse / seekResponse / propertyResponse),
     * with no player: loading, nothing seekable or loaded. Null for messages that aren't requests.
     */
    static Map<String, Object> reply(Map<?, ?> m, Object itemUuid) {
        if (!"request".equals(m.get("kind"))) return null;
        Object type = m.get("type"), id = m.get("messageID");
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        if ("playbackInfo".equals(type)) {
            Map<String, Object> info = new LinkedHashMap<String, Object>();
            if (itemUuid != null) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("uuid", itemUuid);
                info.put("item", item);
            }
            info.put("rate", 0.0);
            info.put("readyToPlay", Boolean.FALSE);
            info.put("playbackLikelyToKeepUp", Boolean.FALSE);
            info.put("droppedVideoFrames", 0L);
            info.put("totalVideoFrames", 0L);
            info.put("decodedFrameCount", 0L);
            info.put("playbackState", "loading");
            info.put("interstitialInfo", new LinkedHashMap<String, Object>());
            r.put("info", info);
            r.put("kind", "response");
            r.put("type", "playbackInfo");
        } else if ("seek".equals(type)) {
            r.put("type", "seek");
            r.put("kind", "response");
        } else if ("property".equals(type) || "getProperty".equals(type)) {
            Object key = m.get("key");
            if (key == null) key = m.get("property");
            if (key != null) r.put("key", key);
            if ("hasEnabledAudio".equals(key)) r.put("value", Boolean.TRUE);
            else if ("muted".equals(key)) r.put("value", Boolean.FALSE);
            r.put("kind", "response");
            r.put("type", "property");
        } else {
            // a request this player doesn't know: an empty answer, so the phone doesn't wait on it
            r.put("type", type);
            r.put("kind", "response");
        }
        if (id != null) r.put("messageID", id);
        return r;
    }

    static String summary(Map<?, ?> message) {
        Object type = message == null ? null : message.get("type");
        String name = type instanceof String && java.util.Arrays.asList("insertPlayQueueItem", "setRate", "seek", "stop",
                "removePlayQueueItem", "playbackInfo", "getProperty", "setProperty").contains(type) ? (String) type : "unknown";
        return "type=" + name + " " + OpackSummary.fields(message, null);
    }
}
