package com.espacelib.server;

import com.espacelib.common.util.Threads;
import com.espacelib.server.store.Models.Audit;
import com.espacelib.server.store.Store;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;

/**
 * Audit log (who did what and when). Writes are handed to a dedicated
 * "audit" thread, so a slow database write never delays the client's request.
 * No personal data and no passwords are written to the log.
 */
public final class AuditService {

    private static final Logger LOG = Logger.getLogger(AuditService.class.getName());
    private final Store store;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(Threads.named("audit", true));

    public AuditService(Store store) {
        this.store = store;
    }

    public void log(String username, String action, String details) {
        Audit a = new Audit(username == null ? "-" : username, action, details == null ? "" : details);
        try {
            writer.execute(() -> {
                try {
                    store.audit(a);
                } catch (RuntimeException e) {
                    LOG.warning("Audit write failed: " + e.getMessage());
                }
            });
        } catch (RejectedExecutionException ignored) {
            // shutting down
        }
    }

    /** Waits until pending entries are written (used by tests). */
    public void flush() throws InterruptedException {
        java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        writer.execute(l::countDown);
        l.await();
    }

    public void shutdown() {
        Threads.shutdown(writer, 2000);
    }
}
