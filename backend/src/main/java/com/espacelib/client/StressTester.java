package com.espacelib.client;

import EspaceIDL.BookingService;
import EspaceIDL.SlotTaken;
import com.espacelib.common.util.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.bson.Document;

/**
 * Concurrency demonstration: N threads send bookRoom() for the SAME room
 * (or workstation), date and slot at exactly the same moment (they all wait on a starting
 * gate, then are released together). The server must accept exactly one
 * and refuse all the others with SlotTaken.
 */
public final class StressTester {

    private StressTester() {}

    public static Document run(BookingService stub, String token, String roomId, String date, int slot, int seat, int threads)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads, Threads.named("stress", true));
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Document>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int n = i + 1;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();                       // starting gate: everybody starts together
                long t0 = System.nanoTime();
                String outcome, detail;
                try {
                    stub.bookRoom(token, roomId, date, slot, seat, 1, "Test de charge - requête " + n);
                    outcome = "SUCCESS";
                    detail = "Réservation confirmée";
                } catch (SlotTaken e) {
                    outcome = "SLOT_TAKEN";
                    detail = e.reason;
                } catch (Exception e) {
                    outcome = "ERROR";
                    detail = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
                }
                return new Document("request", n).append("thread", Thread.currentThread().getName())
                    .append("outcome", outcome).append("detail", detail)
                    .append("ms", (System.nanoTime() - t0) / 1_000_000);
            }));
        }
        ready.await(10, TimeUnit.SECONDS);
        long start = System.nanoTime();
        go.countDown();
        List<Document> results = new ArrayList<>();
        int ok = 0, taken = 0, errors = 0;
        for (Future<Document> f : futures) {
            Document d = f.get(60, TimeUnit.SECONDS);
            results.add(d);
            switch (d.getString("outcome")) {
                case "SUCCESS": ok++; break;
                case "SLOT_TAKEN": taken++; break;
                default: errors++;
            }
        }
        long total = (System.nanoTime() - start) / 1_000_000;
        pool.shutdown();
        return new Document("type", "stressResult").append("threads", threads).append("success", ok)
            .append("slotTaken", taken).append("errors", errors).append("totalMs", total).append("results", results);
    }
}
