package ioniq6.cpclimate;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;

/**
 * CarPlay video, stage 1. When the phone wants to play a video it sends requestUI("videoplayback:"); stock DiPO
 * treats every requestUI as "show the car's own screen" and goes to the launcher, which ends CarPlay's screen.
 * This wraps DiPO's CarPlayService listeners (CarPlayService.cbCarPlayServices, ICarPlayServiceListener) in a
 * proxy that keeps that one request away from DiPO and answers it as LIVI does (stack/video.rs): the car borrows
 * the screen for "VideoPlayback". Everything else goes to DiPO unchanged.
 *
 * Screen loans have an independent session and request number. A rejected or stalled show returns the loan.
 */
final class VideoUi {
    static final String URL = "videoplayback:";
    static final String BORROW_ID = "VideoPlayback";
    static final long RETURN_MS = 4000L;
    static final String PKG = "com.daudio.app.dipo.telechips.";

    static volatile VsChannel.Log out;
    static volatile boolean enabled;
    static volatile Object carPlay;
    private static long sequence, loan, borrower;
    private static boolean acknowledged, submitting, cancelled;
    private static Object lender;
    private static final java.util.Timer timeout = new java.util.Timer("cp-screen-timeout", true);

    static synchronized boolean borrowed() { return loan != 0; }
    static synchronized long reserve(Object service, long owner) {
        if (owner == 0 || owner != VideoMessages.session || carPlay != service || loan != 0) return 0;
        borrower = owner;
        lender = service;
        acknowledged = submitting = cancelled = false;
        return loan = ++sequence;
    }
    static synchronized boolean pending(long owner, long number) {
        return !cancelled && number > 0 && owner == VideoMessages.session && owner == borrower && loan == number;
    }
    static synchronized boolean engineShown(long owner, long number) {
        if (!pending(owner, number)) return false;
        return acknowledged = true;
    }

    /** wraps the session's listeners (again after DiPO adds new ones); safe to call on every session start */
    static synchronized boolean install(Object service, ClassLoader cl) {
        if (!enabled || service == null) return false;
        carPlay = service;
        try {
            Class<?> iface = cl.loadClass(PKG + "ICarPlayServiceListener");
            Field f = service.getClass().getDeclaredField("cbCarPlayServices");
            f.setAccessible(true);
            Object now = f.get(service);
            if (now instanceof ListenerList) return true;   // this session's service is already done
            if (!(now instanceof ArrayList)) {
                log("VIDEO listener list unavailable");
                return false;
            }
            @SuppressWarnings("unchecked")
            ListenerList list = new ListenerList(service, iface, cl, (ArrayList<Object>) now);
            f.set(service, list);
            log("video: " + list.size() + " DiPO listener(s) wrapped (requestUI " + URL + " kept from DiPO)");
            return true;
        } catch (Throwable t) {
            log("VIDEO listener installation failed " + t.getClass().getSimpleName());
            return false;
        }
    }

    static synchronized void detach(Object service) {
        if (carPlay != service) return;
        carPlay = null;
        // Any pending release keeps its own service until the external call finishes.
    }

    static boolean isOurs(Object l) {
        return l != null && Proxy.isProxyClass(l.getClass()) && Proxy.getInvocationHandler(l) instanceof Handler;
    }

    /** DiPO's own listener behind a proxy (or the object itself) */
    static Object unwrap(Object l) {
        return isOurs(l) ? ((Handler) Proxy.getInvocationHandler(l)).dipo : l;
    }

    /**
     * CarPlayService.cbCarPlayServices in place: every listener DiPO adds is stored wrapped, and DiPO's
     * remove/contains/indexOf with its own listener still find the wrapped one (ArrayList compares with equals,
     * which DiPO's listener can't answer for a proxy).
     */
    static final class ListenerList extends ArrayList<Object> {
        private static final long serialVersionUID = 1L;
        final Class<?> iface;
        final ClassLoader cl;
        final Object service;

        ListenerList(Object service, Class<?> iface, ClassLoader cl, ArrayList<Object> from) {
            this.service = service;
            this.iface = iface;
            this.cl = cl;
            for (Object l : from) add(l);
        }

        Object wrap(Object l) {
            return l == null || isOurs(l) || !iface.isInstance(l) ? l
                    : Proxy.newProxyInstance(cl, new Class<?>[] { iface }, new Handler(service, l));
        }

        @Override
        public boolean add(Object l) {
            return super.add(wrap(l));
        }

        @Override
        public void add(int i, Object l) {
            super.add(i, wrap(l));
        }

        @Override
        public Object set(int i, Object l) {
            return super.set(i, wrap(l));
        }

        @Override
        public int indexOf(Object o) {
            Object want = unwrap(o);
            for (int i = 0; i < size(); i++) if (unwrap(get(i)) == want) return i;
            return -1;
        }

        @Override
        public int lastIndexOf(Object o) {
            Object want = unwrap(o);
            for (int i = size() - 1; i >= 0; i--) if (unwrap(get(i)) == want) return i;
            return -1;
        }

        @Override
        public boolean contains(Object o) {
            return indexOf(o) >= 0;
        }

        @Override
        public boolean remove(Object o) {
            int i = indexOf(o);
            if (i < 0) return false;
            remove(i);
            return true;
        }
    }

    static final class Handler implements InvocationHandler {
        final Object service;
        final Object dipo;

        Handler(Object service, Object dipo) {
            this.service = service;
            this.dipo = dipo;
        }

        @Override
        public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
            if (enabled && "onRequestUI".equals(m.getName()) && args != null && args.length == 1 && URL.equals(args[0])) {
                if (service == carPlay) onVideoRequested(service);
                return null;
            }
            if ("equals".equals(m.getName()) && args != null && args.length == 1 && args[0] == proxy) return Boolean.TRUE;
            try {
                return m.invoke(dipo, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }
    }

    static synchronized void endSession(long owner) {
        if (!pending(owner, loan)) return;
        if (submitting) {
            cancelled = true;
            return;
        }
        final Object service = lender;
        final long number = loan;
        loan = -number;
        // Never call into DiPO under the projection/session locks held by a disconnect callback.
        timeout.schedule(new java.util.TimerTask() {
            @Override public void run() { release(service, number, false); }
        }, 0L);
    }

    static void engineClosed(long owner, long number) {
        giveBack(owner, number, false);
    }

    static void giveBack(long owner, long number, boolean timedOut) {
        Object service;
        synchronized (VideoUi.class) {
            if (!pending(owner, number) || (timedOut && acknowledged)) return;
            if (submitting) {
                cancelled = true;
                return;
            }
            service = lender;
            // Block a second borrow until the first unborrow call has returned.
            loan = -number;
        }
        release(service, number, timedOut);
    }

    private static void release(Object service, long number, boolean timedOut) {
        try {
            service.getClass().getMethod("changeModeUnborrowScreen", String.class).invoke(service, BORROW_ID);
            log(timedOut ? "VIDEO screen returned after show timeout" : "VIDEO screen returned");
        } catch (Throwable t) {
            log("VIDEO screen return failed " + t.getClass().getSimpleName());
        } finally {
            synchronized (VideoUi.class) {
                if (loan == -number) { loan = borrower = 0; lender = null; }
            }
        }
    }

    static void onVideoRequested(Object service) {
        final long owner = VideoMessages.session;
        if (owner == 0 || service != carPlay || !VideoMessages.negotiated()) return;
        if (!ParkedVideo.allowed()) {
            log("VIDEO playback withheld: fresh Park, zero speed and an active CarPlay session are required");
            VideoMessages.stopEngine("Park not confirmed");
            return;
        }
        Method show = VideoMessages.engineShow;
        if (show == null) return;
        Method borrow;
        Object priority, constraint;
        try {
            ClassLoader cl = service.getClass().getClassLoader();
            priority = enumValue(cl, "CarPlayTransferPriority", "UserInitiated");
            constraint = enumValue(cl, "CarPlayConstraint", "UserInitiated");
            borrow = service.getClass().getMethod("changeModeBorrowScreen",
                    priority.getClass(), constraint.getClass(), String.class);
        } catch (Throwable t) {
            log("VIDEO borrow unavailable " + t.getClass().getSimpleName());
            return;
        }
        if (!ParkedVideo.allowed()) return;
        final long number;
        synchronized (VideoUi.class) {
            number = reserve(service, owner);
            if (number == 0) return;
            submitting = true;
        }
        try {
            try {
                borrow.invoke(service, priority, constraint, BORROW_ID);
            } finally {
                // A teardown inside the external call cannot return a screen still being lent.
                boolean close;
                synchronized (VideoUi.class) {
                    submitting = false;
                    close = cancelled || owner != VideoMessages.session;
                    if (close) loan = -number;
                }
                if (close) release(service, number, false);
            }
            if (!pending(owner, number)) return;
            timeout.schedule(new java.util.TimerTask() {
                @Override public void run() { giveBack(owner, number, true); }
            }, RETURN_MS);
            show.invoke(null, owner, number);
        } catch (Throwable t) {
            engineClosed(owner, number);
            log("VIDEO show failed " + t.getClass().getSimpleName());
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    static Object enumValue(ClassLoader cl, String type, String name) throws ClassNotFoundException {
        return Enum.valueOf((Class) cl.loadClass(PKG + type), name);
    }

    static void log(String m) {
        VsChannel.Log o = out;
        if (o != null) o.log(m.startsWith("VIDEO ") ? m : "VIDEO " + m);
    }
}
