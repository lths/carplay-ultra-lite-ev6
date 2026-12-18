package ioniq6.cpclimate.video;

import android.os.Handler;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;
import java.lang.reflect.Proxy;
import java.util.Collections;

/** Queue real player callbacks around a service change without using Android or a decoder. */
public final class VideoSessionTest {
    private static int releases;

    private static ExoPlayer player() {
        return (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
                new Class<?>[]{ExoPlayer.class}, (proxy, method, params) -> {
                    if ("release".equals(method.getName())) releases++;
                    else if (!"removeListener".equals(method.getName())) throw new AssertionError(method.getName());
                    return null;
                });
    }

    private static void verify(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("ok   " + name);
    }

    public static void main(String[] args) {
        Video.main = new Handler(null);
        Video.onSession(1);
        Video.main.drain();
        Video.player = player();
        Video.currentUrl = "old";
        Video.itemUuid = "old";
        Video.streamId = 55;
        Video.retrying = true;
        Video.onMessage(1, 55, Collections.emptyMap());
        Video.onShowRequested(1, 1);
        Video.onSession(0);
        Video.onSession(2);
        Video.main.drain();
        if (Video.player != null || Video.currentUrl != null || Video.streamId != -1
                || Video.itemUuid != null || Video.retrying || releases != 1)
            throw new AssertionError("old player or item survived replacement");
        System.out.println("ok   old player released once and its item cleared");

        Video.currentUrl = "new";
        Video.onMessage(1, 55, Collections.emptyMap());
        Video.onShowRequested(1, 1);
        Video.main.drain();
        if (!"new".equals(Video.currentUrl) || releases != 1) throw new AssertionError("stale work ran");
        System.out.println("ok   late commands leave the new player alone");
        Video.onSession(0);
        Video.main.drain();
        if (Video.currentUrl != null) throw new AssertionError("new session teardown failed");
        System.out.println("ok   disconnect clears the replacement item");

        Video.onSession(3);
        Video.main.drain();
        Video.streamId = 12;
        verify("wait for play or show when item arrives first", !Video.startRequested());
        Video.shown = true;
        verify("show before item starts the picture", Video.startRequested());
        Video.shown = false;
        Video.handle(12, Video.dict("type", "setRate", "rate", 1.0));
        verify("early play survives until item arrives", Video.startRequested());
        Video.handle(12, Video.dict("type", "setRate", "rate", 0.0));
        Video.shown = true;
        verify("explicit pause wins over the show request", !Video.startRequested());
        Video.shown = false;
        Video.handle(12, Video.dict("type", "setRate", "rate", 1.0));
        Video.streamId = 13;
        verify("play does not transfer between streams", !Video.startRequested());
        Video.handle(13, Video.dict("type", "setRate", "rate", 1.0));
        Video.onParkLost("test");
        Video.main.drain();
        verify("loss of Park cancels early play", !Video.startRequested());
        Video.handle(13, Video.dict("type", "setRate", "rate", 1.0));
        Video.onSession(0);
        Video.onSession(4);
        Video.main.drain();
        Video.streamId = 13;
        verify("reconnect cancels early play even with a reused stream", !Video.startRequested());

        Video.player = player();
        Video.shown = true;
        Video.currentUrl = "protected";
        Video.itemUuid = "test";
        Video.listener.onPlayerError(new PlaybackException("unsupported", null,
                PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED, 0L) {});
        verify("defer release until error callback completes", Video.player != null);
        Video.main.drain();
        verify("unsupported DRM releases the player and returns the screen", !Video.shown && Video.player == null
                && Video.currentUrl == null && Video.itemUuid == null && releases == 2);
        Video.player = player();
        Video.unsupportedProtection();
        Video.release();
        ExoPlayer replacement = player();
        Video.player = replacement;
        Video.main.drain();
        verify("late DRM cleanup cannot release a replacement", Video.player == replacement && releases == 3);
        Video.shown = true;
        Video.handle(13, Video.dict("type", "insertPlayQueueItem", "item", Video.dict("uuid", "bad-item")));
        verify("missing content location clears the old item and returns the screen",
                Video.player == null && !Video.shown && Video.itemUuid == null && releases == 4);
    }
}
