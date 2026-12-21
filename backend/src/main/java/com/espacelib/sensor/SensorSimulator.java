package com.espacelib.sensor;

import EspaceIDL.SensorService;
import EspaceIDL.SensorServiceHelper;
import com.espacelib.common.corba.OrbManager;
import com.espacelib.common.util.Threads;
import com.espacelib.server.OccupancyService;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Simulates the people-counting sensors placed at the entrance of the
 * free-access spaces (reading room, library). In a real installation these
 * would be infrared or camera counters; here a program produces realistic
 * entries and exits (busier around midday) so the system can be demonstrated.
 *
 * Each zone has its own sensor, run by its own scheduled thread. Every few
 * seconds the sensor calls the CORBA operation SensorService.reportOccupancy()
 * with the number of entries and exits since its last report, signed with
 * HMAC-SHA256.
 *
 *   java -jar espacelib.jar sensor --server http://127.0.0.1:8090
 *        --key-file data/server/sensors.key --zones lecture:60,bibliotheque:40
 *        [--period-ms 3000] [--hour 12]   (--hour simulates a time of day)
 */
public final class SensorSimulator {

    private static final Logger LOG = Logger.getLogger(SensorSimulator.class.getName());

    private final String server;
    private final byte[] key;
    private final Map<String, Integer> zones;
    private final int periodMs;
    private final OrbManager orb = new OrbManager();
    private ScheduledExecutorService timer;
    /** --hour 12 : simulate a given time of day (useful for a demo in the evening). */
    static volatile Double fixedHour;

    public SensorSimulator(String server, byte[] key, Map<String, Integer> zones, int periodMs) {
        this.server = server;
        this.key = key;
        this.zones = zones;
        this.periodMs = periodMs;
    }

    public static SensorSimulator fromArgs(String[] args) throws Exception {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) m.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        if (m.containsKey("hour")) fixedHour = Double.parseDouble(m.get("hour"));
        String server = m.getOrDefault("server", "http://127.0.0.1:8090");
        String keyFile = m.getOrDefault("key-file", "data/server/sensors.key");
        byte[] key = Base64.getDecoder().decode(new String(Files.readAllBytes(Paths.get(keyFile)), StandardCharsets.US_ASCII).trim());
        Map<String, Integer> zones = new HashMap<>();
        for (String z : m.getOrDefault("zones", "lecture:60,bibliotheque:40").split(",")) {
            String[] p = z.split(":");
            zones.put(p[0].trim(), p.length > 1 ? Integer.parseInt(p[1].trim()) : 50);
        }
        return new SensorSimulator(server, key, zones, Integer.parseInt(m.getOrDefault("period-ms", "3000")));
    }

    public void start() throws Exception {
        orb.start("127.0.0.1", 0, 5000, 4);
        String ior = fetch(server + "/sensor-ior");
        SensorService svc = SensorServiceHelper.narrow(orb.resolve(ior));
        timer = Executors.newScheduledThreadPool(zones.size(), Threads.named("sensor", false));
        for (Map.Entry<String, Integer> z : zones.entrySet()) {
            Sensor s = new Sensor("capteur-" + z.getKey(), z.getKey(), z.getValue(), svc);
            timer.scheduleAtFixedRate(s::tick, 500, periodMs, TimeUnit.MILLISECONDS);
            LOG.info("Sensor " + s.sensorId + " started for zone '" + z.getKey() + "' (capacity " + z.getValue() + ")");
        }
    }

    /** One counting sensor: simulates people coming in and out. */
    private final class Sensor {
        final String sensorId;
        final String zoneId;
        final int capacity;
        final SensorService svc;
        final Random rnd = new Random();
        int estimate; // what the sensor believes is the occupancy

        Sensor(String sensorId, String zoneId, int capacity, SensorService svc) {
            this.sensorId = sensorId;
            this.zoneId = zoneId;
            this.capacity = capacity;
            this.svc = svc;
        }

        /** Target occupancy depending on the time of day (busy at midday and mid-afternoon). */
        double target() {
            double h = fixedHour != null ? fixedHour : LocalTime.now().getHour() + LocalTime.now().getMinute() / 60.0;
            if (h < 8 || h > 18) return 0.05;
            return 0.25 + 0.45 * Math.exp(-Math.pow((h - 12.5) / 2.5, 2)) + 0.2 * Math.exp(-Math.pow((h - 15.5) / 1.5, 2));
        }

        void tick() {
            int wanted = (int) Math.round(capacity * target());
            int diff = wanted - estimate;
            int entries = rnd.nextInt(4) + Math.max(0, diff / 3);
            int exits = rnd.nextInt(4) + Math.max(0, -diff / 3);
            exits = Math.min(exits, estimate + entries);
            long ts = System.currentTimeMillis();
            String sig = OccupancyService.sign(key, OccupancyService.signedText(sensorId, zoneId, entries, exits, ts));
            try {
                estimate = svc.reportOccupancy(sensorId, zoneId, entries, exits, ts, sig);
                LOG.info(sensorId + ": +" + entries + " / -" + exits + " -> " + estimate + " person(s) in " + zoneId);
            } catch (Exception e) {
                LOG.warning(sensorId + ": report refused or server unreachable (" + e.getClass().getSimpleName() + ")");
            }
        }
    }

    private static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(3000);
        try (InputStream in = c.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII).trim();
        } finally {
            c.disconnect();
        }
    }

    public static List<String> zoneIds(Map<String, Integer> zones) {
        return new ArrayList<>(zones.keySet());
    }

    public void stop() {
        if (timer != null) Threads.shutdown(timer, 1000);
        orb.shutdown();
    }
}
