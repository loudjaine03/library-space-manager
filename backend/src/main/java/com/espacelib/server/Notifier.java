package com.espacelib.server;

import EspaceIDL.BookingListener;
import EspaceIDL.BookingListenerHelper;
import com.espacelib.common.corba.OrbManager;
import com.espacelib.common.util.Threads;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Live updates through CORBA callbacks.
 *
 * Each client gives the server the IOR of its BookingListener object. When
 * a slot is booked or freed, the server calls onBookingChanged() on every
 * listener; when a sensor reports a new occupancy, onOccupancyChanged(). The calls are made by a pool of "notify" threads, so the client
 * that made the booking gets its answer immediately, without waiting for the
 * notifications. A health check removes listeners that stopped answering.
 */
public final class Notifier {

    private static final Logger LOG = Logger.getLogger(Notifier.class.getName());

    private static final class Entry {
        final BookingListener stub;
        final String username;
        final AtomicInteger failures = new AtomicInteger();

        Entry(BookingListener stub, String username) {
            this.stub = stub;
            this.username = username;
        }
    }

    private final OrbManager orb;
    private final Map<String, Entry> listeners = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4, Threads.named("notify", true));

    public Notifier(OrbManager orb) {
        this.orb = orb;
    }

    public void subscribe(String ior, String username) {
        if (listeners.containsKey(ior)) return;
        BookingListener stub = BookingListenerHelper.narrow(orb.resolve(ior));
        listeners.put(ior, new Entry(stub, username));
        LOG.info("Client listener subscribed (" + username + "), " + listeners.size() + " client(s) connected");
    }

    public void publish(String roomId, String date, int slot, String status) {
        for (Map.Entry<String, Entry> e : listeners.entrySet()) {
            try {
                pool.execute(() -> {
                    try {
                        e.getValue().stub.onBookingChanged(roomId, date, slot, status);
                    } catch (RuntimeException ex) {
                        drop(e.getKey(), e.getValue());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                return; // shutting down
            }
        }
    }

    /** Live occupancy of a free-access space -> every client. */
    public void publishOccupancy(String zoneId, int count, int capacity) {
        for (Map.Entry<String, Entry> e : listeners.entrySet()) {
            try {
                pool.execute(() -> {
                    try {
                        e.getValue().stub.onOccupancyChanged(zoneId, count, capacity);
                    } catch (RuntimeException ex) {
                        drop(e.getKey(), e.getValue());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                return;
            }
        }
    }

    /** Called periodically by the maintenance thread. */
    public void healthCheck() {
        for (Map.Entry<String, Entry> e : listeners.entrySet()) {
            try {
                pool.execute(() -> {
                    try {
                        e.getValue().stub.ping();
                        e.getValue().failures.set(0);
                    } catch (RuntimeException ex) {
                        drop(e.getKey(), e.getValue());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                return;
            }
        }
    }

    private void drop(String ior, Entry e) {
        if (e.failures.incrementAndGet() >= 2 && listeners.remove(ior) != null) {
            LOG.info("Client listener of " + e.username + " removed (not responding)");
        }
    }

    public int size() {
        return listeners.size();
    }

    public void shutdown() {
        Threads.shutdown(pool, 1000);
    }
}
