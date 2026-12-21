package com.espacelib.client;

import EspaceIDL.BookingService;
import EspaceIDL.BookingServiceHelper;
import EspaceIDL.ServerInfo;
import com.espacelib.common.corba.OrbManager;
import com.espacelib.common.util.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.logging.Logger;

/**
 * The client's link to the booking server: fetches the server's IOR, turns
 * it into a CORBA stub (BookingService) and keeps the server's public key.
 * If the server restarts (new IOR), reconnect() fetches the new reference.
 */
public final class ServerConnection {

    private static final Logger LOG = Logger.getLogger(ServerConnection.class.getName());

    private final ClientConfig cfg;
    private final OrbManager orb;
    private volatile BookingService stub;
    private volatile ServerInfo info;

    public ServerConnection(ClientConfig cfg, OrbManager orb) {
        this.cfg = cfg;
        this.orb = orb;
    }

    public synchronized void connect() throws Exception {
        String ior = Validator.ior(fetchIor());
        BookingService s = BookingServiceHelper.narrow(orb.resolve(ior));
        info = s.getServerInfo();        // first remote call: proves the server is reachable
        stub = s;
        LOG.info("Connected to the booking server: " + info.name);
    }

    public BookingService stub() throws Exception {
        if (stub == null) connect();
        return stub;
    }

    public ServerInfo info() throws Exception {
        if (info == null) connect();
        return info;
    }

    /** After a communication failure: forget the stub so the next call reconnects. */
    public void reset() {
        stub = null;
        info = null;
    }

    private String fetchIor() throws IOException {
        if (cfg.serverIorFile != null) {
            return new String(Files.readAllBytes(Paths.get(cfg.serverIorFile)), StandardCharsets.US_ASCII).trim();
        }
        String base = cfg.server.endsWith("/") ? cfg.server.substring(0, cfg.server.length() - 1) : cfg.server;
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/ior").openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(3000);
        try (InputStream in = c.getInputStream()) {
            byte[] b = in.readAllBytes();
            if (b.length > 10000) throw new IOException("IOR too long");
            return new String(b, StandardCharsets.US_ASCII).trim();
        } finally {
            c.disconnect();
        }
    }
}
