package com.espacelib.client;

import com.espacelib.common.util.Threads;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

/**
 * Serves the built React UI (frontend/dist) on 127.0.0.1 so a peer can be
 * used with just a browser, plus /config.json telling the UI which
 * WebSocket port belongs to this peer.
 */
public final class UiHttpServer {

    private static final Logger LOG = Logger.getLogger(UiHttpServer.class.getName());

    private final HttpServer server;
    private final ExecutorService pool = Executors.newFixedThreadPool(2, Threads.named("ui-http", true));
    private final Path root;
    private final String configJson;

    public UiHttpServer(int port, Path uiDir, int wsPort, String serverUrl) throws IOException {
        this.root = uiDir.toAbsolutePath().normalize();
        this.configJson = "{\"wsPort\":" + wsPort + ",\"server\":\"" + serverUrl.replace("\"", "") + "\"}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(pool);
    }

    public void start() {
        server.start();
        if (!Files.isDirectory(root)) {
            LOG.warning("UI folder " + root + " not found. Build it with: cd frontend && npm install && npm run build");
        }
        LOG.info("UI available at http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            if (!"GET".equals(ex.getRequestMethod())) {
                send(ex, 405, "text/plain", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String path = ex.getRequestURI().getPath();
            if (path.equals("/config.json")) {
                send(ex, 200, "application/json", configJson.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/") || path.isEmpty()) path = "/index.html";
            Path file = root.resolve(path.substring(1)).normalize();
            // Path traversal protection: never serve anything outside the UI folder.
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                file = root.resolve("index.html"); // single-page app fallback
                if (!Files.isRegularFile(file)) {
                    send(ex, 404, "text/plain", "UI not built".getBytes(StandardCharsets.UTF_8));
                    return;
                }
            }
            send(ex, 200, contentType(file.getFileName().toString()), Files.readAllBytes(file));
        } finally {
            ex.close();
        }
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        ex.getResponseHeaders().set("Content-Security-Policy",
            "default-src 'self'; connect-src 'self' ws://127.0.0.1:* ws://localhost:*; "
                + "style-src 'self' 'unsafe-inline'; img-src 'self' data:");
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    private static String contentType(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".js")) return "text/javascript; charset=utf-8";
        if (name.endsWith(".css")) return "text/css; charset=utf-8";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    public void stop() {
        server.stop(0);
        Threads.shutdown(pool, 500);
    }
}
