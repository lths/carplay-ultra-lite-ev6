package ioniq6.cpclimate.video;

import android.os.Handler;
import com.google.android.exoplayer2.ExoPlayer;
import java.lang.reflect.Proxy;
import java.util.Collections;

/** Queue real player callbacks around a service change without using Android or a decoder. */
public final class VideoSessionTest {
    private static int releases;

    public static void main(String[] args) {
        Video.main = new Handler(null);
        Video.onSession(1);
        Video.main.drain();
        Video.player = (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
                new Class<?>[]{ExoPlayer.class}, (proxy, method, params) -> {
                    if ("release".equals(method.getName())) releases++;
                    else if (!"removeListener".equals(method.getName())) throw new AssertionError(method.getName());
                    return null;
                });
        Video.currentUrl = "old";
        Video.itemUuid = "old";
        Video.streamId = 55;
        Video.retrying = true;
        Video.onMessage(1, 55, Collections.emptyMap());
        Video.onShowRequested(1);
        Video.onSession(0);
        Video.onSession(2);
        Video.main.drain();
        if (Video.player != null || Video.currentUrl != null || Video.streamId != -1
                || Video.itemUuid != null || Video.retrying || releases != 1)
            throw new AssertionError("old player or item survived replacement");
        System.out.println("ok   old player released once and its item cleared");

        Video.currentUrl = "new";
        Video.onMessage(1, 55, Collections.emptyMap());
        Video.onShowRequested(1);
        Video.main.drain();
        if (!"new".equals(Video.currentUrl) || releases != 1) throw new AssertionError("stale work ran");
        System.out.println("ok   late commands leave the new player alone");
        Video.onSession(0);
        Video.main.drain();
        if (Video.currentUrl != null) throw new AssertionError("new session teardown failed");
        System.out.println("ok   disconnect clears the replacement item");
    }
}
