package com.espacelib.client;

import com.espacelib.common.corba.OrbManager;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

/**
 * A EspaceLib client: connects to the booking server over CORBA, activates
 * its own BookingListener (for live updates) and serves the web interface
 * to the local browser.
 */
public final class ClientApp {

    private static final Logger LOG = Logger.getLogger(ClientApp.class.getName());

    public final ClientConfig cfg;
    public final OrbManager orb = new OrbManager();
    public ServerConnection server;
    public WsGateway gateway;
    private UiHttpServer ui;

    public ClientApp(ClientConfig cfg) {
        this.cfg = cfg;
    }

    public void start() throws Exception {
        orb.start(cfg.host, 0, cfg.rpcTimeoutMs, 8);
        server = new ServerConnection(cfg, orb);
        try {
            server.connect();
        } catch (Exception e) {
            LOG.warning("Booking server not reachable yet (" + e.getClass().getSimpleName()
                + "). Is the server started? The client will retry on the next action.");
        }
        Set<String> origins = new HashSet<>();
        for (String h : new String[] {"127.0.0.1", "localhost"}) {
            origins.add("http://" + h + ":" + cfg.uiPort);
            origins.add("http://" + h + ":5173");
        }
        gateway = new WsGateway(cfg.wsPort, server, origins);
        String listenerIor = orb.activate(new BookingListenerImpl(gateway::broadcast));
        gateway.setListenerIor(listenerIor);
        gateway.start();
        if (cfg.uiPort > 0) {
            ui = new UiHttpServer(cfg.uiPort, cfg.uiDir, cfg.wsPort, cfg.server);
            ui.start();
        }
        LOG.info("Client ready. Open http://127.0.0.1:" + cfg.uiPort + "/ in your browser");
    }

    public void stop() {
        if (gateway != null) gateway.shutdown();
        if (ui != null) ui.stop();
        orb.shutdown();
    }
}
