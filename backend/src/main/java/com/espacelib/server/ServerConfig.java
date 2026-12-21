package com.espacelib.server;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/** Command-line options of the booking server. Each option can also be an env variable ESPACELIB_<NAME>. */
public final class ServerConfig {

    public String host = "127.0.0.1";
    public int corbaPort = 9000;
    public int httpPort = 8090;
    public String storage = "mongo";
    public String mongoUri = "mongodb://127.0.0.1:27017";
    public String mongoDb = "espacelib";
    public Path dataDir = Paths.get("data/server");
    public int openingHour = 8;
    public int slotCount = 10;          // 08:00 -> 18:00
    public int maxDaysAhead = 14;
    public int maxBookingsPerDay = 3;   // per member
    public int sessionMinutes = 30;
    public int corbaThreads = 32;
    public int argonMemoryKiB = 65536;
    public int argonIterations = 3;
    public String masterPassword;       // from env/arg, else asked in the console
    public String adminPassword;        // first start only, else asked in the console

    public static ServerConfig fromArgs(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--help")) {
                System.out.println(String.join("\n",
                    "EspaceLib booking server",
                    "  --host <ip>            IP written into the server's CORBA reference (default 127.0.0.1)",
                    "  --corba-port <n>       CORBA port (default 9000)",
                    "  --http-port <n>        port where clients fetch the server IOR (default 8090)",
                    "  --storage mongo|memory (default mongo)",
                    "  --mongo-uri <uri>      (default mongodb://127.0.0.1:27017)",
                    "  --mongo-db <name>      (default espacelib)",
                    "  --data-dir <path>      key store folder (default data/server)",
                    "  env ESPACELIB_MASTER_PASSWORD / ESPACELIB_ADMIN_PASSWORD to avoid console prompts"));
                System.exit(0);
            }
            if (!args[i].startsWith("--") || i + 1 >= args.length) throw new IllegalArgumentException("Bad argument: " + args[i]);
            m.put(args[i].substring(2), args[++i]);
        }
        ServerConfig c = new ServerConfig();
        c.host = get(m, "host", c.host);
        c.corbaPort = Integer.parseInt(get(m, "corba-port", "" + c.corbaPort));
        c.httpPort = Integer.parseInt(get(m, "http-port", "" + c.httpPort));
        c.storage = get(m, "storage", c.storage);
        c.mongoUri = get(m, "mongo-uri", c.mongoUri);
        c.mongoDb = get(m, "mongo-db", c.mongoDb);
        c.dataDir = Paths.get(get(m, "data-dir", c.dataDir.toString()));
        c.maxDaysAhead = Integer.parseInt(get(m, "max-days", "" + c.maxDaysAhead));
        c.sessionMinutes = Integer.parseInt(get(m, "session-minutes", "" + c.sessionMinutes));
        c.argonMemoryKiB = Integer.parseInt(get(m, "argon-memory-kib", "" + c.argonMemoryKiB));
        c.argonIterations = Integer.parseInt(get(m, "argon-iterations", "" + c.argonIterations));
        c.masterPassword = get(m, "master-password", null);
        c.adminPassword = get(m, "admin-password", null);
        if (!c.storage.equals("mongo") && !c.storage.equals("memory")) throw new IllegalArgumentException("--storage mongo|memory");
        return c;
    }

    private static String get(Map<String, String> m, String k, String def) {
        if (m.containsKey(k)) return m.get(k);
        String env = System.getenv("ESPACELIB_" + k.toUpperCase().replace('-', '_'));
        return env != null ? env : def;
    }

    public String slotLabel(int slot) {
        int h = openingHour + slot;
        return String.format("%02d:00 - %02d:00", h, h + 1);
    }
}
