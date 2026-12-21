package com.espacelib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import EspaceIDL.AuthFailed;
import EspaceIDL.Booking;
import EspaceIDL.BookingListenerPOA;
import EspaceIDL.BookingService;
import EspaceIDL.BookingServiceHelper;
import EspaceIDL.InvalidRequest;
import EspaceIDL.NotAuthorized;
import EspaceIDL.Session;
import EspaceIDL.Seat;
import EspaceIDL.SensorService;
import EspaceIDL.SensorServiceHelper;
import EspaceIDL.Slot;
import EspaceIDL.Zone;
import com.espacelib.server.OccupancyService;
import EspaceIDL.SlotTaken;
import com.espacelib.client.StressTester;
import com.espacelib.common.corba.OrbManager;
import com.espacelib.common.crypto.SealedBox;
import com.espacelib.server.BookingServer;
import com.espacelib.server.ServerConfig;
import com.espacelib.server.store.InMemoryStore;
import com.espacelib.server.store.Models;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Starts a real booking server (own ORB, in-memory store) and talks to it
 * through a real CORBA client ORB, exactly like the client application.
 */
class BookingSystemIT {

    static BookingServer server;
    static InMemoryStore store;
    static OrbManager clientOrb;
    static BookingService svc;
    static String pub;
    static final String TOMORROW = LocalDate.now().plusDays(1).toString();

    @BeforeAll
    static void start() throws Exception {
        ServerConfig cfg = ServerConfig.fromArgs(new String[] {"--storage", "memory", "--corba-port", "0",
            "--http-port", "0", "--data-dir", Files.createTempDirectory("srv").toString()});
        cfg.argonMemoryKiB = 1024;
        cfg.argonIterations = 1;
        cfg.masterPassword = "master-pass1";
        cfg.adminPassword = "admin-pass1";
        store = new InMemoryStore();
        server = new BookingServer(cfg, store);
        server.start();
        clientOrb = new OrbManager();
        clientOrb.start("127.0.0.1", 0, 8000, 8);
        svc = BookingServiceHelper.narrow(clientOrb.resolve(server.ior));
        pub = svc.getServerInfo().publicKey;
        register("student1", "STUDENT");
        register("student2", "STUDENT");
        register("teacher1", "TEACHER");
    }

    @AfterAll
    static void stop() {
        clientOrb.shutdown();
        server.stop();
    }

    static void register(String u, String category) throws Exception {
        svc.registerMember(u, "Utilisateur " + u.replaceAll("\\d", ""), u + "@univ.dz", "0555 12 34 56",
            category, SealedBox.seal(pub, u, "password123"));
    }

    static String login(String u, String pw) throws Exception {
        return svc.login(u, SealedBox.seal(pub, u, pw)).token;
    }

    @Test
    void loginRegisterAndEncryptedPersonalData() throws Exception {
        Session s = svc.login("student1", SealedBox.seal(pub, "student1", "password123"));
        assertEquals("student1@univ.dz", s.user.email);
        assertEquals("MEMBER", s.user.role);
        Models.User stored = store.user("student1").orElseThrow();
        assertFalse(stored.email.ciphertext.contains("univ"));       // e-mail encrypted at rest
        assertTrue(stored.passwordHash.startsWith("$argon2id$"));    // password only hashed
        assertThrows(AuthFailed.class, () -> login("student1", "wrongpass1"));
        assertThrows(InvalidRequest.class, () -> register("student1", "STUDENT")); // duplicate username
    }

    @Test
    void replayedPasswordIsRefused() throws Exception {
        String blob = SealedBox.seal(pub, "student2", "password123");
        assertNotNull(svc.login("student2", blob).token);
        assertThrows(AuthFailed.class, () -> svc.login("student2", blob));
    }

    @Test
    void bookingConflictAndCancellation() throws Exception {
        String a = login("student1", "password123");
        String b = login("student2", "password123");
        Booking bk = svc.bookRoom(a, "reunion-a", TOMORROW, 3, 0, 4, "Réunion du club de robotique");
        assertEquals("CONFIRMED", bk.status);
        assertEquals("Réunion du club de robotique", bk.purpose);
        SlotTaken e = assertThrows(SlotTaken.class, () -> svc.bookRoom(b, "reunion-a", TOMORROW, 3, 0, 2, "Révisions"));
        assertTrue(e.reason.contains("réservé"));
        // the stored purpose is encrypted
        assertFalse(store.booking(bk.bookingId).orElseThrow().purpose.ciphertext.contains("robotique"));
        // another member cannot cancel it
        assertThrows(NotAuthorized.class, () -> svc.cancelBooking(b, bk.bookingId));
        svc.cancelBooking(a, bk.bookingId);
        Slot[] slots = svc.getAvailability(b, "reunion-a", TOMORROW);
        assertTrue(slots[3].free);
        assertNotNull(svc.bookRoom(b, "reunion-a", TOMORROW, 3, 0, 2, "Révisions"));
    }

    @Test
    void fiftySimultaneousRequestsOnlyOneWins() throws Exception {
        String admin = login("admin", "admin-pass1");
        Document r = StressTester.run(svc, admin, "info-tp1", TOMORROW, 5, 0, 50);
        assertEquals(1, r.getInteger("success"));
        assertEquals(49, r.getInteger("slotTaken"));
        assertEquals(0, r.getInteger("errors"));
        long active = store.activeBookings("info-tp1", TOMORROW).stream().filter(x -> x.slot == 5).count();
        assertEquals(1, active);
        // the same with ONE workstation of the open-access room
        Document w = StressTester.run(svc, admin, "postes", TOMORROW, 6, 7, 50);
        assertEquals(1, w.getInteger("success"));
        assertEquals(49, w.getInteger("slotTaken"));
    }

    @Test
    void workstationBooking() throws Exception {
        String a = login("student1", "password123");
        String b = login("student2", "password123");
        String day = LocalDate.now().plusDays(3).toString();
        Booking p3 = svc.bookRoom(a, "postes", day, 4, 3, 1, "");
        assertEquals(3, p3.seat);
        // the same workstation is refused, another one is fine
        assertThrows(SlotTaken.class, () -> svc.bookRoom(b, "postes", day, 4, 3, 1, ""));
        Booking auto = svc.bookRoom(b, "postes", day, 4, 0, 1, "");   // 0 = first free workstation
        assertEquals(1, auto.seat);
        Slot[] slots = svc.getAvailability(a, "postes", day);
        assertEquals(14, slots[4].freeSeats);
        assertEquals(16, slots[4].totalSeats);
        Seat[] seats = svc.getSeats(a, "postes", day, 4);
        assertTrue(seats[2].mine);
        assertFalse(seats[0].free);
        // free-access spaces cannot be booked
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(a, "lecture", day, 1, 0, 1, "Lecture"));
    }

    @Test
    void sensorsReportOccupancySecurely() throws Exception {
        SensorService sensors = SensorServiceHelper.narrow(clientOrb.resolve(server.sensorIor));
        long ts = System.currentTimeMillis();
        String sig = OccupancyService.sign(server.sensorKey, OccupancyService.signedText("capteur-lecture", "lecture", 7, 2, ts));
        assertEquals(5, sensors.reportOccupancy("capteur-lecture", "lecture", 7, 2, ts, sig));
        // replay of the same report is refused
        assertThrows(NotAuthorized.class, () -> sensors.reportOccupancy("capteur-lecture", "lecture", 7, 2, ts, sig));
        // a forged signature is refused
        assertThrows(NotAuthorized.class, () -> sensors.reportOccupancy("capteur-lecture", "lecture", 50, 0,
            System.currentTimeMillis(), "AAAA"));
        // an old report is refused
        long old = System.currentTimeMillis() - 10 * 60_000;
        assertThrows(NotAuthorized.class, () -> sensors.reportOccupancy("capteur-x", "lecture", 1, 0, old,
            OccupancyService.sign(server.sensorKey, OccupancyService.signedText("capteur-x", "lecture", 1, 0, old))));
        // members see the live count
        Zone[] zones = svc.getOccupancy(login("student1", "password123"));
        Zone lecture = java.util.Arrays.stream(zones).filter(z -> z.zoneId.equals("lecture")).findFirst().orElseThrow();
        assertEquals(5, lecture.count);
        assertEquals(60, lecture.capacity);
    }

    @Test
    void privilegesAndRules() throws Exception {
        String st = login("student1", "password123");
        String te = login("teacher1", "password123");
        // privileges: conference, multimedia and computer labs are for teachers and staff
        assertThrows(NotAuthorized.class, () -> svc.bookRoom(st, "conference", TOMORROW, 2, 0, 30, "Exposé"));
        assertThrows(NotAuthorized.class, () -> svc.bookRoom(st, "multimedia", TOMORROW, 2, 0, 5, "Film"));
        assertThrows(NotAuthorized.class, () -> svc.bookRoom(st, "info-tp2", TOMORROW, 2, 0, 5, "TP"));
        assertNotNull(svc.bookRoom(te, "conference", TOMORROW, 2, 0, 30, "Soutenance"));
        // teachers can also book a workstation; students can book meeting rooms
        assertNotNull(svc.bookRoom(te, "postes", TOMORROW, 3, 0, 1, ""));
        // administrator operations are refused to members
        assertThrows(NotAuthorized.class, () -> svc.allBookings(st, TOMORROW));
        assertThrows(NotAuthorized.class, () -> svc.statistics(st));
        // capacity, past slots, out-of-range dates
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(st, "reunion-b", TOMORROW, 1, 0, 7, "Trop de monde"));
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(st, "reunion-b", LocalDate.now().minusDays(1).toString(), 1, 0, 2, "Hier"));
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(st, "reunion-b", LocalDate.now().plusDays(30).toString(), 1, 0, 2, "Trop tard"));
        // a member cannot be in two places at the same hour
        String day = LocalDate.now().plusDays(2).toString();
        svc.bookRoom(st, "reunion-b", day, 0, 0, 2, "Groupe A");
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(st, "postes", day, 0, 0, 1, ""));
        // at most 3 bookings per day
        svc.bookRoom(st, "reunion-b", day, 1, 0, 2, "Groupe A");
        svc.bookRoom(st, "postes", day, 2, 0, 1, "");
        assertThrows(InvalidRequest.class, () -> svc.bookRoom(st, "reunion-b", day, 3, 0, 2, "Groupe A"));
        // invalid token
        assertThrows(NotAuthorized.class, () -> svc.listRooms("not-a-token"));
    }

    @Test
    void serverCallsTheClientBackOnChanges() throws Exception {
        CopyOnWriteArrayList<String> events = new CopyOnWriteArrayList<>();
        String listenerIor = clientOrb.activate(new BookingListenerPOA() {
            @Override
            public void onBookingChanged(String roomId, String date, int slot, String status) {
                events.add(roomId + "|" + date + "|" + slot + "|" + status);
            }

            @Override
            public void onOccupancyChanged(String zoneId, int count, int capacity) {
                events.add("occupancy|" + zoneId + "|" + count);
            }

            @Override
            public boolean ping() {
                return true;
            }
        });
        String t = login("teacher1", "password123");
        svc.subscribe(t, listenerIor);
        svc.bookRoom(t, "multimedia", TOMORROW, 7, 0, 5, "Projection");
        long end = System.currentTimeMillis() + 5000;
        while (events.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(50);
        assertTrue(events.contains("multimedia|" + TOMORROW + "|7|BOOKED"), events.toString());
    }

    @Test
    void lockoutAfterFiveFailures() throws Exception {
        register("victim1", "STUDENT");
        for (int i = 0; i < 5; i++) {
            assertThrows(AuthFailed.class, () -> login("victim1", "badpass99"));
        }
        AuthFailed e = assertThrows(AuthFailed.class, () -> login("victim1", "password123"));
        assertTrue(e.reason.contains("Trop de tentatives"), e.reason);
    }
}
