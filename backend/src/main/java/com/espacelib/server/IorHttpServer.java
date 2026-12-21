package com.espacelib.server;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Tiny HTTP endpoint that gives the server's CORBA object references:
 * GET /ior (BookingService, for clients) and GET /sensor-ior (SensorService,
 * for sensors). A client only needs the server address, e.g.
 * --server http://192.168.1.10:8090. The IOR is public information (an
 * address), so serving it in clear is fine.
 */
public final class IorHttpServer {

    private final HttpServer server;

    public IorHttpServer(int port, String ior, String sensorIor) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        serve("/ior", ior);
        serve("/sensor-ior", sensorIor);
    }

    private void serve(String path, String ior) {
        byte[] body = ior.getBytes(StandardCharsets.US_ASCII);
        server.createContext(path, ex -> {
            ex.getResponseHeaders().set("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }
}
