package com.espacelib;

import com.espacelib.client.ClientApp;
import com.espacelib.client.ClientConfig;
import com.espacelib.common.util.LogSetup;
import com.espacelib.server.BookingServer;
import com.espacelib.server.ServerConfig;
import com.espacelib.sensor.SensorSimulator;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

/**
 * Entry point.
 *   java -jar espacelib.jar server [options]   starts the booking server
 *   java -jar espacelib.jar client [options]   starts a client (web interface)
 *   java -jar espacelib.jar sensor [options]   starts the simulated occupancy sensors
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || !java.util.List.of("server", "client", "sensor").contains(args[0])) {
            System.out.println("Usage:\n  java -jar espacelib.jar server [--help]\n  java -jar espacelib.jar client [--help]"
                + "\n  java -jar espacelib.jar sensor [--server http://IP:8090] [--key-file data/server/sensors.key]");
            System.exit(1);
        }
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        CountDownLatch stopped = new CountDownLatch(1);
        if (args[0].equals("server")) {
            ServerConfig cfg = ServerConfig.fromArgs(rest);
            LogSetup.init("serveur");
            BookingServer server = new BookingServer(cfg, BookingServer.createStore(cfg));
            try {
                server.start();
            } catch (Exception e) {
                System.err.println("\nCannot start the server: " + e.getMessage()
                    + (cfg.storage.equals("mongo") ? "\n  Is MongoDB running on " + cfg.mongoUri + " ?" : ""));
                System.exit(2);
            }
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.stop();
                stopped.countDown();
            }, "shutdown"));
        } else if (args[0].equals("sensor")) {
            LogSetup.init("capteurs");
            SensorSimulator sim = SensorSimulator.fromArgs(rest);
            sim.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                sim.stop();
                stopped.countDown();
            }, "shutdown"));
        } else {
            ClientConfig cfg = ClientConfig.fromArgs(rest);
            LogSetup.init(cfg.name);
            ClientApp client = new ClientApp(cfg);
            client.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                client.stop();
                stopped.countDown();
            }, "shutdown"));
        }
        stopped.await();
    }
}
