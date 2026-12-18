package ioniq6.cpclimate;

import android.os.Handler;
import com.daudio.app.dipo.telechips.*;
import ioniq6.cpclimate.video.Video;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Real screen callbacks and player with simulated feedback, service and main queue. */
class ParkedVideo {
    static boolean value;
    static boolean allowed() { return value; }
}
class CpClimate {
    static boolean videoAllowed() { return ParkedVideo.allowed(); }
}
class VsChannel {
    interface Log { void log(String line); }
}
class VideoMessages {
    static long session;
    static Method engineShow;
    static boolean negotiated() { return true; }
    static void stopEngine(String why) { Video.onParkLost(why); }
}

public class ScreenLoanTest {
    int borrows, returns;
    boolean disconnect, earlyReturn;
    public void changeModeBorrowScreen(CarPlayTransferPriority p, CarPlayConstraint c, String reason) {
        borrows++;
        if (disconnect) {
            VideoUi.endSession(VideoMessages.session);
            VideoMessages.session = 0;
            VideoUi.detach(this);
            earlyReturn = returns == borrows;
        }
    }
    public void changeModeUnborrowScreen(String reason) { returns++; }

    static void check(String label, boolean result) {
        if (!result) throw new AssertionError(label);
        System.out.println("ok " + label);
    }
    public static void main(String[] args) throws Exception {
        ScreenLoanTest service = new ScreenLoanTest();
        Handler handler = new Handler(null);
        Field main = Video.class.getDeclaredField("main");
        main.setAccessible(true);
        main.set(null, handler);
        VideoMessages.engineShow = Video.class.getMethod("onShowRequested", long.class, long.class);
        VideoMessages.session = 7;
        VideoUi.enabled = true;
        VideoUi.carPlay = service;
        Video.onSession(7);
        handler.drain();
        ParkedVideo.value = true;
        VideoUi.onVideoRequested(service);
        check("show queued after borrow", VideoUi.borrowed() && service.borrows == 1);
        ParkedVideo.value = false;
        handler.drain();
        check("loss of Park before show returns once", service.returns == 1 && !VideoUi.borrowed());
        VideoMessages.stopEngine("feedback expired");
        handler.drain();
        check("repeat stop is harmless", service.returns == 1 && !VideoUi.borrowed());
        ParkedVideo.value = true;
        service.disconnect = true;
        VideoUi.onVideoRequested(service);
        handler.drain();
        check("synchronous disconnect during borrow returns the old service once",
                service.borrows == 2 && service.returns == 2 && !service.earlyReturn && !VideoUi.borrowed());
    }
}
