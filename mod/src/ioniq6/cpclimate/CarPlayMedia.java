package ioniq6.cpclimate;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Forward media buttons and the optional startup Home button through DiPO's CarPlayService.
 */
final class CarPlayMedia implements VehicleState.Controls, DashboardMediaProtocol.Receiver {
    static final long RELEASE_DELAY_MS = 100;
    private static final long HOME_CHECK_MS = 500;
    private static final int FAST_HOME_CHECKS = 12;
    private static final long BACKGROUND_HOME_CHECK_MS = 2000;

    interface Later {
        void post(Runnable action, long delayMs);
    }

    interface Foreground {
        boolean carPlayVisible();
    }

    private final Later later;
    private final VsChannel.Log out;
    private Session current;

    private static final class Session {
        final Object service;
        final Method onConsumer;
        final Class<?> consumer;
        final DashboardMediaProtocol.State dashboard;
        boolean dashboardPending;

        Session(Object service) throws Exception {
            this.service = service;
            Method found = null;
            for (Method m : service.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!"onConsumer".equals(m.getName()) || p.length != 2 || !p[0].isEnum() || p[1] != boolean.class) continue;
                if (found != null) throw new IllegalStateException("ambiguous onConsumer signature");
                found = m;
            }
            if (found == null) throw new NoSuchMethodException("onConsumer(enum, boolean)");
            onConsumer = found;
            consumer = found.getParameterTypes()[0];
            long id;
            do { id = UUID.randomUUID().getLeastSignificantBits(); } while (id == 0);
            int enabled = 0;
            for (DashboardMediaProtocol.Action action : DashboardMediaProtocol.Action.values()) {
                for (Object value : consumer.getEnumConstants()) {
                    if (action.consumer.equals(((Enum<?>) value).name())) enabled |= action.bit();
                }
            }
            dashboard = new DashboardMediaProtocol.State(id, enabled);
        }

        Object button(String name) throws Exception {
            Object value = consumer.getField(name).get(null);
            if (!consumer.isInstance(value)) throw new IllegalStateException("invalid consumer " + name);
            return value;
        }

        String homeButton() {
            for (Object value : consumer.getEnumConstants()) {
                String name = ((Enum<?>) value).name();
                if ("ACHome".equals(name) || "Home".equals(name)) return name;
            }
            return null;
        }
    }

    CarPlayMedia(Later later, VsChannel.Log out) {
        this.later = later;
        this.out = out;
    }

    synchronized void started(Object service, Foreground startupHome) {
        if (current != null && current.service == service) return;
        current = null;
        final Session session;
        try {
            session = new Session(service);
        } catch (Throwable t) {
            out.log("MEDIA controls unavailable: " + t);
            return;
        }
        current = session;
        out.log("MEDIA CarPlay connected; manual media controls attached");
        if (startupHome == null) return;
        String button = session.homeButton();
        if (button == null) {
            out.log("MEDIA startup Home unavailable: DiPO has no named Home consumer control");
            return;
        }
        later.post(new Runnable() {
            private int checks;

            @Override public void run() {
                synchronized (CarPlayMedia.this) {
                    if (current != session) return;
                }
                if (startupHome.carPlayVisible()) {
                    out.log("MEDIA first foreground; requesting CarPlay Home");
                    press(session, button, false);
                } else {
                    if (++checks == FAST_HOME_CHECKS) out.log("MEDIA startup Home pending first foreground");
                    later.post(this, checks < FAST_HOME_CHECKS ? HOME_CHECK_MS : BACKGROUND_HOME_CHECK_MS);
                }
            }
        }, HOME_CHECK_MS);
    }

    synchronized void ended(Object service) {
        if (current == null || current.service != service) return;
        current = null;
        out.log("MEDIA CarPlay ended; manual media controls detached");
    }

    @Override public synchronized DashboardMediaProtocol.State status() {
        return current == null ? DashboardMediaProtocol.OFF : current.dashboard;
    }

    @Override public synchronized boolean press(long owner, DashboardMediaProtocol.Action action) {
        Session session = current;
        if (session == null || session.dashboard.session != owner
                || !session.dashboard.has(action) || session.dashboardPending) return false;
        session.dashboardPending = true;
        later.post(() -> press(session, action.consumer, true), 0);
        return true;
    }

    private void press(final Session session, final String name, boolean dashboard) {
        final Object button;
        synchronized (this) {
            if (current != session) return;
        }
        try {
            button = session.button(name);
        } catch (Throwable t) {
            if (dashboard) releaseDashboard(session);
            out.log("MEDIA " + name + " unavailable: " + t);
            return;
        }
        // Always pair a press with a release, even when invocation reports an error.
        try {
            out.log("MEDIA " + name + " down: " + session.onConsumer.invoke(session.service, button, true));
        } catch (Throwable t) {
            out.log("MEDIA " + name + " down failed: " + t);
        } finally {
            later.post(new Runnable() {
                @Override public void run() {
                    synchronized (CarPlayMedia.this) {
                        if (current != session) return; // never release into a new connection
                    }
                    try {
                        out.log("MEDIA " + name + " up: " + session.onConsumer.invoke(session.service, button, false));
                    } catch (Throwable t) {
                        out.log("MEDIA " + name + " up failed: " + t);
                    } finally {
                        if (dashboard) releaseDashboard(session);
                    }
                }
            }, RELEASE_DELAY_MS);
        }
    }

    private synchronized void releaseDashboard(Session session) {
        session.dashboardPending = false;
    }

    @Override public void pressed(String name, Object value) {
        final Session session;
        synchronized (this) {
            session = current;
        }
        if (session == null) return;
        for (DashboardMediaProtocol.Action action : DashboardMediaProtocol.Action.values()) {
            if (!action.control.equals(name)) continue;
            later.post(() -> press(session, action.consumer, false), 0);
            return;
        }
    }
}
