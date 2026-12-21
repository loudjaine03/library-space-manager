package com.espacelib.common.util;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Concurrency helpers. */
public final class Threads {

    private static final Logger LOG = Logger.getLogger(Threads.class.getName());

    private Threads() {}

    /** Thread factory giving readable names ("sender-1", "discovery-rx", ...). */
    public static ThreadFactory named(String prefix, boolean daemon) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(() -> {
                try {
                    r.run();
                } catch (Throwable e) {
                    LOG.log(Level.SEVERE, "Uncaught error in " + Thread.currentThread().getName(), e);
                }
            }, prefix + "-" + n.incrementAndGet());
            t.setDaemon(daemon);
            return t;
        };
    }

    public static void shutdown(ExecutorService ex, long waitMs) {
        if (ex == null) return;
        ex.shutdown();
        try {
            if (!ex.awaitTermination(waitMs, TimeUnit.MILLISECONDS)) ex.shutdownNow();
        } catch (InterruptedException e) {
            ex.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Runs tasks one at a time, in submission order, on top of a shared pool.
     *
     * DirectTalk gives every remote peer its own SerialExecutor ("lane"):
     * messages to the SAME peer are delivered strictly in order, while
     * messages to DIFFERENT peers are delivered in parallel by the pool.
     * (Pattern from the java.util.concurrent.Executor documentation.)
     */
    public static final class SerialExecutor implements Executor {
        private final Queue<Runnable> tasks = new ArrayDeque<>();
        private final Executor pool;
        private Runnable active;

        public SerialExecutor(Executor pool) {
            this.pool = pool;
        }

        @Override
        public synchronized void execute(Runnable r) {
            tasks.add(() -> {
                try {
                    r.run();
                } finally {
                    scheduleNext();
                }
            });
            if (active == null) scheduleNext();
        }

        private synchronized void scheduleNext() {
            if ((active = tasks.poll()) != null) {
                try {
                    pool.execute(active);
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    active = null; // pool is shutting down
                    tasks.clear();
                }
            }
        }
    }
}
