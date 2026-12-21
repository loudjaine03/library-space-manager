package com.espacelib.client;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Command-line options of a client. */
public final class ClientConfig {

    /** Where to fetch the server's IOR, e.g. http://192.168.1.10:8090 */
    public String server = "http://127.0.0.1:8090";
    /** Alternative: a file containing the server IOR (data/server/server.ior). */
    public String serverIorFile;
    /** IP written into this client's listener reference (the server calls it back). */
    public String host;
    public int wsPort = 7001;
    public int uiPort = 8001;
    public Path uiDir = Paths.get("frontend/dist");
    public int rpcTimeoutMs = 8000;
    public String name = "client";

    public static ClientConfig fromArgs(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--help")) {
                System.out.println(String.join("\n",
                    "EspaceLib client",
                    "  --server <url>        server address (default http://127.0.0.1:8090)",
                    "  --server-ior-file <f> or read the server IOR from a file",
                    "  --host <ip>           this computer's IP, used by the server to send live updates",
                    "  --ws-port <n>         local WebSocket port (default 7001)",
                    "  --ui-port <n>         local web interface port (default 8001)",
                    "  --ui-dir <path>       built web interface (default frontend/dist)"));
                System.exit(0);
            }
            if (!args[i].startsWith("--") || i + 1 >= args.length) throw new IllegalArgumentException("Bad argument: " + args[i]);
            m.put(args[i].substring(2), args[++i]);
        }
        ClientConfig c = new ClientConfig();
        c.server = m.getOrDefault("server", c.server);
        c.serverIorFile = m.get("server-ior-file");
        c.wsPort = Integer.parseInt(m.getOrDefault("ws-port", "" + c.wsPort));
        c.uiPort = Integer.parseInt(m.getOrDefault("ui-port", "" + c.uiPort));
        c.uiDir = Paths.get(m.getOrDefault("ui-dir", c.uiDir.toString()));
        c.name = m.getOrDefault("name", "client-" + c.uiPort);
        c.host = m.get("host");
        if (c.host == null) {
            String serverHost = "127.0.0.1";
            try {
                serverHost = URI.create(c.server).getHost();
            } catch (RuntimeException ignored) {
                // keep default
            }
            boolean local = serverHost == null || serverHost.equals("127.0.0.1") || serverHost.equals("localhost");
            c.host = local ? "127.0.0.1" : lanAddress();
        }
        return c;
    }

    static String lanAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
            // fall back
        }
        return "127.0.0.1";
    }
}
