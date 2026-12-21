package com.espacelib.server;

import com.espacelib.common.util.Threads;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Background tasks of the server, run by a scheduled thread ("maintenance"):
 *  - every 30 s: remove expired sessions, forget old replay-cache entries,
 *    check that client listeners are still alive;
 *  - every 60 s: mark bookings whose slot has started as COMPLETED and log
 *    a short activity summary.
 */
public final class MaintenanceService {

    private static final Logger LOG = Logger.getLogger(MaintenanceService.class.getName());

    private final ScheduledExecutorService timer =
        Executors.newScheduledThreadPool(1, Threads.named("maintenance", true));
    private final SessionManager sessions;
    private final AuthService auth;
    private final BookingManager bookings;
    private final Notifier notifier;

    public MaintenanceService(SessionManager sessions, AuthService auth, BookingManager bookings, Notifier notifier) {
        this.sessions = sessions;
        this.auth = auth;
        this.bookings = bookings;
        this.notifier = notifier;
    }

    public void start() {
        timer.scheduleWithFixedDelay(() -> {
            int expired = sessions.cleanup();
            auth.cleanupReplayCache();
            notifier.healthCheck();
            if (expired > 0) LOG.info(expired + " expired session(s) removed");
        }, 30, 30, TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(() -> {
            int done = bookings.completePast();
            LOG.info("Activity: " + sessions.active() + " session(s), " + notifier.size() + " client(s), "
                + bookings.confirmedCount.get() + " booking(s) confirmed, " + bookings.refusedCount.get()
                + " refused" + (done > 0 ? ", " + done + " marked completed" : ""));
        }, 5, 60, TimeUnit.SECONDS);
    }

    public void stop() {
        Threads.shutdown(timer, 1000);
    }
}
