package ioniq6.cpclimate;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** Native command datagrams and private video URL fields must survive transport without reaching logs. */
public final class VideoMessagesTest {
    static int fails;
    static void check(String name, boolean ok) { if (!ok) fails++; System.out.println((ok ? "ok   " : "FAIL ") + name); }
    static Map<String, Object> map(Object... kv) { Map<String, Object> m = new LinkedHashMap<String, Object>(); for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]); return m; }
    public static void main(String[] args) throws Exception {
        Map<String, Object> request = map("type", "insertPlayQueueItem", "kind", "request", "messageID", 23L,
                "item", map("uuid", "test-item", "url", "https://test.invalid/private-title/movie.m3u8?token=private-token"));
        long sid = 0x1020304050607080L;
        byte[] key = new byte[16];
        Arrays.fill(key, (byte)5);
        byte[] packet = VideoMessages.datagram(sid, request, key);
        check("token matches current session", VideoMessages.matches(packet, packet.length, key));
        check("reject absent, truncated and stale tokens", !VideoMessages.matches(packet, packet.length, null)
                && !VideoMessages.matches(packet, 27, key)
                && !VideoMessages.matches(packet, packet.length, new byte[16]));
        check("outbound video commands have the native CPV4 header", packet[0] == 'C' && packet[3] == '4');
        check("64-bit stream ID survives the command bridge", VideoMessages.sid(packet) == sid);
        packet[3] = '1';
        check("old framing cannot reach player", VideoMessages.message(packet, packet.length) == null);
        packet[3] = '3';
        Map<?, ?> read = VideoMessages.message(packet, packet.length);
        check("nested binary plists retain the video item", request.equals(read));
        String log = VideoMessages.summary(read);
        check("video diagnostics omit URLs, titles, UUIDs and tokens", !log.contains("private-") && !log.contains("test-item") && !log.contains("test.invalid") && log.contains("insertPlayQueueItem"));
        check("unknown message names cannot inject text into diagnostics", !VideoMessages.summary(map("type", "private-token")).contains("private-token"));
        check("truncated native datagrams are rejected", VideoMessages.message(new byte[11], 11) == null);
        Map<String, Object> answer = VideoMessages.reply(map("kind", "request", "type", "playbackInfo", "messageID", 9L), "test-item");
        check("requests get a correlated playbackInfo response", Long.valueOf(9).equals(answer.get("messageID")) && "response".equals(answer.get("kind")));
        check("notifications do not generate response loops", VideoMessages.reply(map("kind", "event", "type", "setRate"), null) == null);
        sessionReplacement(new File(args[0]));
        loopback(new File(args[0]));
        System.exit(fails == 0 ? 0 : 1);
    }

    private static final java.util.concurrent.BlockingQueue<Long> received =
            new java.util.concurrent.LinkedBlockingQueue<>();
    public static void onMessage(long owner, long sid, Map<?, ?> data) { received.add(sid); }

    private static void loopback(File root) throws Exception {
        File dir = new File(root, "loopback");
        if (!dir.mkdir()) throw new AssertionError();
        Negotiation.reset(dir, ignored -> {});
        offer(new File(dir, Negotiation.NAME), 2, 7000);
        VideoMessages bridge = new VideoMessages(dir, ignored -> {});
        VideoMessages.engineSession = VideoMessagesTest.class.getMethod("onSession", long.class);
        VideoMessages.engineMessage = VideoMessagesTest.class.getMethod("onMessage", long.class, long.class, Map.class);
        VideoUi.enabled = true;
        bridge.start();
        File flag = new File(dir, VideoMessages.ENABLE);
        for (int i = 0; i < 100 && !flag.isFile(); i++) Thread.sleep(10);
        check("loopback ready before advertisement", flag.isFile());
        File token = new File(dir, VideoMessages.TOKEN);
        VideoMessages.sessionChanged(7);
        byte[] old = Files.readAllBytes(token.toPath());
        VideoMessages.sessionChanged(8);
        byte[] current = Files.readAllBytes(token.toPath());
        try (java.net.DatagramSocket socket = new java.net.DatagramSocket()) {
            for (byte[] key : new byte[][]{old, current}) {
                byte[] d = VideoMessages.datagram(key == old ? 140 : 4294967436L, map("type","stop"), key);
                d[3] = '3';
                socket.send(new java.net.DatagramPacket(d, d.length,
                        java.net.InetAddress.getByName("127.0.0.1"), VideoMessages.PORT));
            }
            check("only fresh datagram reaches player with original ID",
                    Long.valueOf(4294967436L).equals(received.poll(2, java.util.concurrent.TimeUnit.SECONDS)));
        }
        VideoMessages.sessionChanged(0);
    }

    private static final List<Long> transitions = new ArrayList<>();
    public static void onSession(long next) { transitions.add(next); }

    static final class FakeService {
        final ArrayList<Object> cbCarPlayServices = new ArrayList<>();
        int returns;
        public void changeModeUnborrowScreen(String id) { returns++; }
    }

    static void offer(File file, int mask, int port) throws Exception {
        Files.write(file.toPath(), new byte[]{(byte)('0'+mask), (byte)(port >> 8), (byte)port},
                java.nio.file.StandardOpenOption.APPEND);
    }

    public static void brokenSession(long next) { throw new IllegalStateException("fixture"); }

    private static void sessionReplacement(File dir) throws Exception {
        VideoContext context = new VideoContext(() -> 0L, () -> null);
        CpClimate.Projection projection = new CpClimate.Projection(context, dir, new VsChannel[2], ignored -> {});
        VideoMessages bridge = new VideoMessages(dir, ignored -> {});
        VideoMessages.engineSession = VideoMessagesTest.class.getMethod("onSession", long.class);
        VideoUi.enabled = true;
        Object first = new FakeService(), second = new FakeService();
        List<File> files = new ArrayList<>();
        for (String name : new String[]{"cpc-video-proxy.bplist", "cpc-video-params.bplist", "cpc-vs-4.key", "cpc-vs-5.key"})
            files.add(new File(dir, name));
        File other = new File(dir, "cpc-vs-0.key");
        Files.write(other.toPath(), new byte[]{1});
        File guard = new File(dir, CpClimate.GUARD_FILE);
        Files.write(guard.toPath(), new byte[]{1});
        File setup = new File(dir, Negotiation.NAME);
        for (int port : new int[] {0, 7100, 7101}) {
            Negotiation.reset(dir, ignored -> {});
            offer(setup, 1, 7100);
            Negotiation.boundary(dir, true, ignored -> {});
            Negotiation.marker(dir, 'C', ignored -> {});
            offer(setup, 2, port);
            check("new offer isolated " + port, Negotiation.options(dir) == 1);
            Negotiation.boundary(dir, false, ignored -> {});
            Negotiation.boundary(dir, true, ignored -> {});
            check("created service receives its own offer " + port, Negotiation.options(dir) == 2);
            offer(setup, 3, 0);
            Negotiation.boundary(dir, false, ignored -> {});
            Negotiation.boundary(dir, true, ignored -> {});
            check("unbound portless offer cannot survive teardown " + port, Negotiation.options(dir) == -1);
        }
        check("fresh discovery", Negotiation.reset(dir, ignored -> {}));
        offer(setup, 1, 7100);
        projection.start(first, false);
        check("early SETUP survives session start", Negotiation.options(dir) == 1 && !VideoMessages.negotiated());
        for (File file : files) Files.write(file.toPath(), new byte[]{2});
        bridge.itemUuid = "old";
        bridge.outbox.add(new Object[]{1L, map(), 1L});
        check("duplicate starts preserve the active session", !projection.start(first, false)
                && transitions.equals(Arrays.asList(1L)) && files.stream().allMatch(File::exists));
        long loan = VideoUi.reserve(first, 1);
        VideoUi.giveBack(1, loan, true);
        long again = VideoUi.reserve(first, 1);
        VideoUi.engineClosed(1, loan);
        check("unacknowledged loan returned and old close cannot release a newer loan",
                loan > 0 && again > loan && VideoUi.engineShown(1, again));
        VideoUi.giveBack(1, again, true);
        check("timeout cannot close shown screen", VideoUi.borrowed());
        VideoUi.engineClosed(1, again);
        VideoUi.engineClosed(1, again);
        check("each loan returned once", !VideoUi.borrowed() && ((FakeService)first).returns == 2);
        File token = new File(dir, VideoMessages.TOKEN);
        byte[] firstToken = Files.readAllBytes(token.toPath());
        projection.created(second);
        offer(setup, 0, 7101);
        check("early replacement does not modify active options", Negotiation.options(dir) == 1);
        check("replacement ends the previous player before attaching the next", projection.start(second, false)
                && transitions.equals(Arrays.asList(1L, 0L, 2L)) && context.sessionId() == 2
                && VideoUi.carPlay == second && VideoMessages.session == 2);
        check("replacement clears only the video credentials and pending replies", files.stream().noneMatch(File::exists)
                && other.exists() && bridge.outbox.isEmpty() && bridge.itemUuid == null);
        VideoMessages.engineSend(1L, 10L, map());
        check("a late reply cannot start a sender for the next phone", bridge.sender == null);
        for (File file : files) Files.write(file.toPath(), new byte[]{3});
        check("early declined decision survives replacement", Negotiation.options(dir) == 0);
        check("replacement rotates the token", firstToken.length == 16 &&
                !Arrays.equals(firstToken, Files.readAllBytes(token.toPath())));
        offer(setup, 3, 7101);
        check("same-port renegotiation enables video", VideoMessages.negotiated());
        projection.healthy(first, 1);
        projection.healthy(second, 1);
        check("late healthy timer keeps guard", guard.exists());
        projection.healthy(second, 2);
        check("healthy current session clears guard", !guard.exists());
        check("late finalization leaves the new session alone", projection.finish(first) == 0
                && files.stream().allMatch(File::exists) && VideoMessages.session == 2 && VideoUi.carPlay == second);
        check("late finalization preserves negotiation", Negotiation.options(dir) == 3);
        check("ordinary finalization also clears the player and files exactly once", projection.finish(second) == 2
                && projection.finish(second) == 0 && files.stream().noneMatch(File::exists)
                && transitions.equals(Arrays.asList(1L, 0L, 2L, 0L)) && VideoMessages.session == 0
                && context.sessionId() == 0 && VideoUi.carPlay == null);
        check("finalization resets discovery", "discovery".equals(Negotiation.describe(dir)));
        check("finalization clears token", !token.exists());
        File flag = new File(dir, VideoMessages.ENABLE);
        Files.write(flag.toPath(), new byte[]{'1'});
        check("credentials that cannot be removed disable playback", projection.start(first, false)
                && files.get(0).mkdir() && new File(files.get(0), "busy").createNewFile()
                && projection.finish(first) == 3 && !VideoUi.enabled && VideoMessages.session == 0);
        check("cleanup failure revokes native video", !flag.exists() && !token.exists());
        Files.write(flag.toPath(), new byte[]{'1'});
        VideoUi.enabled = true;
        VideoMessages.engineSession = VideoMessagesTest.class.getMethod("brokenSession", long.class);
        VideoMessages.sessionChanged(4);
        check("engine failure revokes both sides", !VideoUi.enabled && !flag.exists()
                && !token.exists() && VideoMessages.session == 0);
        Files.write(flag.toPath(), new byte[]{'1'});
        VideoUi.enabled = true;
        projection.start(new Object(), false);
        check("listener setup failure revokes both sides", !flag.exists() && !VideoUi.enabled);
    }
}
