package com.espacelib.server;

import com.espacelib.common.corba.OrbManager;
import com.espacelib.common.crypto.KeyStoreManager;
import com.espacelib.common.crypto.PasswordHasher;
import com.espacelib.common.crypto.ServerKeys;
import com.espacelib.common.util.Validator;
import com.espacelib.server.store.InMemoryStore;
import com.espacelib.server.store.Models.Mode;
import com.espacelib.server.store.Models.Room;
import java.util.List;
import com.espacelib.server.store.MongoStore;
import com.espacelib.server.store.Store;
import java.io.BufferedReader;
import java.io.Console;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.logging.Logger;

/**
 * The booking server: one process, two CORBA objects (BookingService for
 * the clients, SensorService for the people-counting sensors), one MongoDB
 * database.
 *
 * Start-up:
 *  1. open MongoDB;
 *  2. unlock the key store with the master password (asked in the console);
 *  3. on first start: create the rooms and the administrator account;
 *  4. start the ORB, activate the servants, publish their IORs (files + HTTP);
 *  5. start the background threads.
 */
public final class BookingServer {

    private static final Logger LOG = Logger.getLogger(BookingServer.class.getName());

    public final ServerConfig cfg;
    public final Store store;
    public final OrbManager orb = new OrbManager();
    public ServerKeys keys;
    public SessionManager sessions;
    public AuthService auth;
    public BookingManager bookings;
    public Notifier notifier;
    public AuditService audit;
    public String ior;
    public String sensorIor;
    public OccupancyService occupancy;
    public byte[] sensorKey;
    private MaintenanceService maintenance;
    private IorHttpServer http;

    public BookingServer(ServerConfig cfg, Store store) {
        this.cfg = cfg;
        this.store = store;
    }

    public void start() throws Exception {
        store.init();

        PasswordHasher hasher = new PasswordHasher(cfg.argonMemoryKiB, cfg.argonIterations, 1);
        KeyStoreManager ks = new KeyStoreManager(cfg.dataDir, hasher);
        if (!ks.exists()) {
            char[] master = askPassword(cfg.masterPassword,
                "Premier démarrage : choisissez le MOT DE PASSE MAÎTRE du serveur (protège les clés) : ", true);
            keys = ks.create(master);
            LOG.info("Key store created in " + cfg.dataDir.resolve("keystore.json"));
        } else {
            char[] master = askPassword(cfg.masterPassword, "Mot de passe maître du serveur : ", false);
            try {
                keys = ks.unlock(master);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Wrong master password: the key store cannot be unlocked");
            }
        }
        LOG.info("Server keys unlocked (key id " + keys.keyId + ")");

        FieldCrypto crypto = new FieldCrypto(keys.dataKey());
        sessions = new SessionManager(cfg.sessionMinutes);
        audit = new AuditService(store);
        notifier = new Notifier(orb);
        auth = new AuthService(store, keys, crypto, hasher, sessions, audit);
        bookings = new BookingManager(store, cfg, crypto, audit, notifier, Clock.systemDefaultZone());
        sensorKey = OccupancyService.loadOrCreateKey(cfg.dataDir);
        occupancy = new OccupancyService(store, notifier, sensorKey);

        if (store.rooms().isEmpty()) seedRooms();
        if (!store.hasUsers()) {
            char[] pw = askPassword(cfg.adminPassword,
                "Premier démarrage : choisissez le mot de passe du compte 'admin' : ", true);
            Validator.password(new String(pw));
            auth.createAdmin("admin", pw);
            LOG.info("Administrator account 'admin' created");
        }

        orb.start(cfg.host, cfg.corbaPort, 5000, cfg.corbaThreads);
        ior = orb.activate(new BookingServiceImpl(cfg, store, sessions, auth, bookings, notifier, audit,
            keys.publicKeyB64, occupancy));
        sensorIor = orb.activate(new SensorServiceImpl(occupancy));
        Files.createDirectories(cfg.dataDir);
        Files.write(cfg.dataDir.resolve("server.ior"), ior.getBytes(StandardCharsets.US_ASCII));
        Files.write(cfg.dataDir.resolve("sensor.ior"), sensorIor.getBytes(StandardCharsets.US_ASCII));
        if (cfg.httpPort > 0) {
            http = new IorHttpServer(cfg.httpPort, ior, sensorIor);
            http.start();
        }
        maintenance = new MaintenanceService(sessions, auth, bookings, notifier);
        maintenance.start();
        audit.log("system", "SERVER_START", cfg.host + ":" + cfg.corbaPort);
        LOG.info("BookingService ready on " + cfg.host + ":" + cfg.corbaPort
            + (cfg.httpPort > 0 ? "  (clients: --server http://" + cfg.host + ":" + cfg.httpPort + ")" : ""));
    }

    /** The spaces of the médiathèque, created on first start. */
    private void seedRooms() {
        List<String> teachers = List.of("TEACHER", "STAFF");
        List<String> everyone = List.of("STUDENT", "TEACHER", "STAFF");
        room("conference", "Salle de conférence", "CONFERENCE", Mode.WHOLE, 80, teachers,
            "Vidéoprojecteur, sonorisation, micros, visioconférence",
            "Conférences, séminaires et soutenances.");
        room("multimedia", "Salle multimédia", "MULTIMEDIA", Mode.WHOLE, 12, teachers,
            "Écran géant, matériel audio-vidéo, studio d'enregistrement",
            "Projections, montage vidéo et enregistrement de cours.");
        room("info-tp1", "Salle informatique TP 1", "COMPUTER_LAB", Mode.WHOLE, 20, teachers,
            "20 PC Windows, vidéoprojecteur, imprimante", "Cours et travaux pratiques encadrés.");
        room("info-tp2", "Salle informatique TP 2", "COMPUTER_LAB", Mode.WHOLE, 20, teachers,
            "20 PC Linux, vidéoprojecteur", "Cours de programmation et logiciels libres.");
        room("postes", "Salle informatique en libre-service", "COMPUTER_OPEN", Mode.SEAT, 16, everyone,
            "16 postes avec Internet, bureautique et imprimante partagée",
            "Réservation d'un poste individuel pour une heure.");
        room("reunion-a", "Salle de réunion A", "MEETING", Mode.WHOLE, 12, everyone,
            "Grande table, tableau blanc, écran", "Réunions de clubs, d'associations et de groupes de travail.");
        room("reunion-b", "Salle de réunion B", "MEETING", Mode.WHOLE, 6, everyone,
            "Table, écran mural", "Petites réunions et travail en groupe.");
        room("lecture", "Salle de lecture", "READING", Mode.FREE, 60, List.of(),
            "60 places assises, Wi-Fi, prises électriques", "Accès libre, sans réservation. Silence demandé.");
        room("bibliotheque", "Bibliothèque", "LIBRARY", Mode.FREE, 40, List.of(),
            "Rayonnages, 40 places, catalogue en ligne", "Accès libre pour consulter et emprunter des ouvrages.");
        LOG.info("9 spaces created");
    }

    private void room(String id, String name, String type, Mode mode, int cap, List<String> allowed,
                      String equipment, String description) {
        Room r = new Room();
        r.roomId = id;
        r.name = name;
        r.type = type;
        r.mode = mode;
        r.allowedCategories = new java.util.ArrayList<>(allowed);
        r.capacity = cap;
        r.equipment = equipment;
        r.description = description;
        r.open = true;
        store.saveRoom(r);
    }

    /** Password from config/env, else read in the console without echo. */
    private static char[] askPassword(String given, String prompt, boolean confirm) throws Exception {
        if (given != null && !given.isEmpty()) return given.toCharArray();
        Console c = System.console();
        if (c != null) {
            while (true) {
                char[] a = c.readPassword(prompt);
                if (a == null || a.length < 8) {
                    System.out.println("  (8 caractères minimum)");
                    continue;
                }
                if (!confirm) return a;
                char[] b = c.readPassword("Confirmez : ");
                if (java.util.Arrays.equals(a, b)) return a;
                System.out.println("  Les mots de passe ne correspondent pas.");
            }
        }
        System.out.print(prompt);
        BufferedReader r = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line = r.readLine();
        if (line == null || line.trim().length() < 8) throw new IllegalStateException("password missing (8 characters minimum)");
        return line.trim().toCharArray();
    }

    public void stop() {
        if (audit != null) audit.log("system", "SERVER_STOP", "");
        if (maintenance != null) maintenance.stop();
        if (http != null) http.stop();
        if (notifier != null) notifier.shutdown();
        orb.shutdown();
        if (audit != null) audit.shutdown();
        store.close();
    }

    public static Store createStore(ServerConfig cfg) {
        return cfg.storage.equals("memory") ? new InMemoryStore() : new MongoStore(cfg.mongoUri, cfg.mongoDb);
    }
}
