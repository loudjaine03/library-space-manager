package com.espacelib.server;

import com.espacelib.common.util.Validator;
import com.espacelib.common.util.Validator.ValidationException;
import com.espacelib.server.Errors.NotAuthorizedError;
import com.espacelib.server.store.Models.Mode;
import com.espacelib.server.store.Models.Occupancy;
import com.espacelib.server.store.Models.Room;
import com.espacelib.server.store.Store;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Live occupancy of the free-access spaces (reading room, library).
 *
 * These spaces are not booked. People-counting sensors at the entrance
 * (infrared or camera counters) report how many people came in and went out.
 * Here the sensors are simulated by a separate program ("sensor" mode) that
 * calls the CORBA operation SensorService.reportOccupancy().
 *
 * Security of the sensor reports:
 *  - each report is signed with HMAC-SHA256 using a secret key shared with
 *    the sensors (data/server/sensors.key, outside the database);
 *  - the timestamp must be recent (+/- 60 s) and strictly increasing for
 *    each sensor, so a captured report cannot be replayed;
 *  - the count can never go below 0 or above 150% of the capacity.
 *
 * Concurrency: several sensors report at the same time from different ORB
 * threads; each zone's count is updated inside a synchronized block, and the
 * last accepted timestamp per sensor is kept in a ConcurrentHashMap.
 */
public final class OccupancyService {

    private static final Logger LOG = Logger.getLogger(OccupancyService.class.getName());
    private static final long MAX_SKEW_MS = 60_000;

    private final Store store;
    private final Notifier notifier;
    private final byte[] key;
    private final ConcurrentHashMap<String, Long> lastTimestamp = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> zoneLocks = new ConcurrentHashMap<>();

    public OccupancyService(Store store, Notifier notifier, byte[] key) {
        this.store = store;
        this.notifier = notifier;
        this.key = key;
    }

    /** Loads the sensors' key, or creates it (32 random bytes) on first start. */
    public static byte[] loadOrCreateKey(Path dir) throws IOException {
        Path file = dir.resolve("sensors.key");
        if (Files.exists(file)) {
            return Base64.getDecoder().decode(new String(Files.readAllBytes(file), StandardCharsets.US_ASCII).trim());
        }
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        Files.createDirectories(dir);
        Files.write(file, Base64.getEncoder().encodeToString(k).getBytes(StandardCharsets.US_ASCII));
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // Windows
        }
        LOG.info("Sensor key created in " + file + " (copy it to the sensor computers)");
        return k;
    }

    /** Text that is signed by a sensor. */
    public static String signedText(String sensorId, String zoneId, int entries, int exits, long ts) {
        return "occupancy|" + sensorId + "|" + zoneId + "|" + entries + "|" + exits + "|" + ts;
    }

    public static String sign(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Called by the SensorService servant. @return the new count */
    public int report(String sensorId, String zoneId, int entries, int exits, long ts, String signature) {
        Validator.sensorId(sensorId);
        Validator.roomId(zoneId);
        Validator.range(entries, 0, 200, "entries");
        Validator.range(exits, 0, 200, "exits");
        String expected = sign(key, signedText(sensorId, zoneId, entries, exits, ts));
        if (signature == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            LOG.warning("Rejected sensor report with a bad signature (" + sensorId + ")");
            throw new NotAuthorizedError("Signature du capteur invalide");
        }
        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) > MAX_SKEW_MS) throw new NotAuthorizedError("Rapport du capteur trop ancien");
        Long prev = lastTimestamp.get(sensorId);
        if (prev != null && ts <= prev) throw new NotAuthorizedError("Rapport du capteur rejoué");
        lastTimestamp.put(sensorId, ts);

        Room zone = store.room(zoneId).orElseThrow(() -> new ValidationException("Espace inconnu"));
        if (zone.mode != Mode.FREE) throw new ValidationException("Cet espace n'a pas de capteur d'affluence");
        int count;
        synchronized (zoneLocks.computeIfAbsent(zoneId, k -> new Object())) {
            Occupancy o = store.occupancy(zoneId).orElseGet(() -> {
                Occupancy n = new Occupancy();
                n.zoneId = zoneId;
                return n;
            });
            int max = zone.capacity * 3 / 2;
            o.count = Math.max(0, Math.min(max, o.count + entries - exits));
            o.updatedAt = now;
            o.sensorId = sensorId;
            store.saveOccupancy(o);
            count = o.count;
        }
        notifier.publishOccupancy(zoneId, count, zone.capacity);
        return count;
    }

    /** Free-access spaces with their current occupancy: {room, occupancy or null}. */
    public List<Object[]> zones() {
        List<Object[]> out = new ArrayList<>();
        for (Room r : store.rooms()) {
            if (r.mode != Mode.FREE) continue;
            out.add(new Object[] {r, store.occupancy(r.roomId).orElse(null)});
        }
        return out;
    }
}
