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
        byte[] packet = VideoMessages.datagram(sid, request);
        check("outbound video commands have the native CPV2 header", packet[0] == 'C' && packet[3] == '2');
        check("64-bit stream ID survives the command bridge", VideoMessages.sid(packet) == sid);
        packet[3] = '1';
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
        System.exit(fails == 0 ? 0 : 1);
    }

    private static final List<Long> transitions = new ArrayList<>();
    public static void onSession(long next) { transitions.add(next); }

    private static void sessionReplacement(File dir) throws Exception {
        VideoContext context = new VideoContext(() -> 0L, () -> null);
        CpClimate.Projection projection = new CpClimate.Projection(context, dir, new VsChannel[2], ignored -> {});
        VideoMessages bridge = new VideoMessages(ignored -> {});
        VideoMessages.engineSession = VideoMessagesTest.class.getMethod("onSession", long.class);
        VideoUi.enabled = true;
        Object first = new Object(), second = new Object();
        List<File> files = new ArrayList<>();
        for (String name : new String[]{"cpc-video-proxy.bplist", "cpc-video-params.bplist", "cpc-vs-4.key", "cpc-vs-5.key"})
            files.add(new File(dir, name));
        File other = new File(dir, "cpc-vs-0.key");
        Files.write(other.toPath(), new byte[]{1});
        projection.start(first, false);
        for (File file : files) Files.write(file.toPath(), new byte[]{2});
        bridge.itemUuid = "old";
        bridge.outbox.add(new Object[]{1L, map(), 1L});
        check("duplicate starts preserve the active session", !projection.start(first, false)
                && transitions.equals(Arrays.asList(1L)) && files.stream().allMatch(File::exists));
        check("replacement ends the previous player before attaching the next", projection.start(second, false)
                && transitions.equals(Arrays.asList(1L, 0L, 2L)) && context.sessionId() == 2
                && VideoUi.carPlay == second && VideoMessages.session == 2);
        check("replacement clears only the video credentials and pending replies", files.stream().noneMatch(File::exists)
                && other.exists() && bridge.outbox.isEmpty() && bridge.itemUuid == null);
        VideoMessages.engineSend(1L, 10L, map());
        check("a late reply cannot start a sender for the next phone", bridge.sender == null);
        for (File file : files) Files.write(file.toPath(), new byte[]{3});
        check("late finalization leaves the new session alone", projection.finish(first) == 0
                && files.stream().allMatch(File::exists) && VideoMessages.session == 2 && VideoUi.carPlay == second);
        check("ordinary finalization also clears the player and files exactly once", projection.finish(second) == 2
                && projection.finish(second) == 0 && files.stream().noneMatch(File::exists)
                && transitions.equals(Arrays.asList(1L, 0L, 2L, 0L)) && VideoMessages.session == 0
                && context.sessionId() == 0 && VideoUi.carPlay == null);
        check("credentials that cannot be removed disable playback", projection.start(first, false)
                && files.get(0).mkdir() && new File(files.get(0), "busy").createNewFile()
                && projection.finish(first) == 3 && !VideoUi.enabled && VideoMessages.session == 0);
    }
}
