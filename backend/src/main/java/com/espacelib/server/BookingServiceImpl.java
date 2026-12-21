package com.espacelib.server;

import EspaceIDL.AuditEntry;
import EspaceIDL.AuthFailed;
import EspaceIDL.Booking;
import EspaceIDL.BookingServicePOA;
import EspaceIDL.InvalidRequest;
import EspaceIDL.NotAuthorized;
import EspaceIDL.Room;
import EspaceIDL.Seat;
import EspaceIDL.Zone;
import EspaceIDL.RoomStat;
import EspaceIDL.ServerInfo;
import EspaceIDL.Session;
import EspaceIDL.Slot;
import EspaceIDL.SlotTaken;
import EspaceIDL.UserInfo;
import com.espacelib.common.util.Validator;
import com.espacelib.common.util.Validator.ValidationException;
import com.espacelib.server.Errors.AuthFailedError;
import com.espacelib.server.Errors.NotAuthorizedError;
import com.espacelib.server.Errors.SlotTakenError;
import com.espacelib.server.store.Models;
import com.espacelib.server.store.Models.Status;
import com.espacelib.server.store.Store;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The CORBA servant: the remote object that clients call.
 *
 * Every method runs on a thread of the ORB's thread pool, so many clients
 * are served at the same time. The methods only check the session, convert
 * between IDL structures and the server's model, and turn business errors
 * into the CORBA exceptions declared in the IDL.
 */
public final class BookingServiceImpl extends BookingServicePOA {

    private static final Logger LOG = Logger.getLogger(BookingServiceImpl.class.getName());

    private final ServerConfig cfg;
    private final Store store;
    private final SessionManager sessions;
    private final AuthService auth;
    private final BookingManager bookings;
    private final Notifier notifier;
    private final AuditService audit;
    private final String publicKey;
    private final OccupancyService occupancy;

    public BookingServiceImpl(ServerConfig cfg, Store store, SessionManager sessions, AuthService auth,
                              BookingManager bookings, Notifier notifier, AuditService audit, String publicKey,
                              OccupancyService occupancy) {
        this.occupancy = occupancy;
        this.cfg = cfg;
        this.store = store;
        this.sessions = sessions;
        this.auth = auth;
        this.bookings = bookings;
        this.notifier = notifier;
        this.audit = audit;
        this.publicKey = publicKey;
    }

    @Override
    public ServerInfo getServerInfo() {
        return new ServerInfo("Médiathèque universitaire", publicKey, cfg.openingHour, cfg.slotCount, cfg.maxDaysAhead);
    }

    @Override
    public void registerMember(String username, String fullName, String email, String phone, String category,
                               String sealedPassword) throws InvalidRequest {
        try {
            auth.register(username, fullName, email, phone, category, sealedPassword);
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        } catch (RuntimeException e) {
            throw internal(e, new InvalidRequest("Erreur interne"));
        }
    }

    @Override
    public Session login(String username, String sealedPassword) throws AuthFailed {
        try {
            Object[] r = auth.login(username, sealedPassword);
            SessionManager.Session s = (SessionManager.Session) r[1];
            return new Session((String) r[0], userInfo((Models.User) r[2]), s.expiresAt());
        } catch (AuthFailedError e) {
            throw new AuthFailed(e.getMessage());
        } catch (RuntimeException e) {
            throw internal(e, new AuthFailed("Erreur interne"));
        }
    }

    @Override
    public void logout(String token) {
        sessions.get(token).ifPresent(s -> audit.log(s.username, "LOGOUT", ""));
        sessions.remove(token);
    }

    @Override
    public Room[] listRooms(String token) throws NotAuthorized {
        session(token);
        return bookings.rooms().stream().map(BookingServiceImpl::room).toArray(Room[]::new);
    }

    @Override
    public Slot[] getAvailability(String token, String roomId, String date) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            List<BookingManager.SlotState> a = bookings.availability(s, roomId, date);
            Slot[] out = new Slot[a.size()];
            for (int i = 0; i < out.length; i++) {
                BookingManager.SlotState v = a.get(i);
                out[i] = new Slot(i, cfg.slotLabel(i), v.free, v.mine, v.past, v.freeSeats, v.totalSeats);
            }
            return out;
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }

    @Override
    public Seat[] getSeats(String token, String roomId, String date, int slot) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            return bookings.seats(s, roomId, date, slot).stream()
                .map(v -> new Seat(v[0], v[1] == 1, v[2] == 1)).toArray(Seat[]::new);
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }

    @Override
    public Zone[] getOccupancy(String token) throws NotAuthorized {
        session(token);
        return occupancy.zones().stream().map(z -> {
            Models.Room r = (Models.Room) z[0];
            Models.Occupancy o = (Models.Occupancy) z[1];
            return new Zone(r.roomId, nz(r.name), r.capacity, o == null ? 0 : o.count,
                o == null ? 0 : o.updatedAt, o == null ? "" : nz(o.sensorId));
        }).toArray(Zone[]::new);
    }

    @Override
    public Booking bookRoom(String token, String roomId, String date, int slot, int seat, int participants, String purpose)
            throws SlotTaken, NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            return booking(bookings.book(s, roomId, date, slot, seat, participants, purpose), names());
        } catch (SlotTakenError e) {
            throw new SlotTaken(e.getMessage());
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        } catch (RuntimeException e) {
            throw internal(e, new InvalidRequest("Erreur interne"));
        }
    }

    @Override
    public void cancelBooking(String token, String bookingId) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            bookings.cancel(s, bookingId);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }

    @Override
    public Booking[] myBookings(String token) throws NotAuthorized {
        SessionManager.Session s = session(token);
        Map<String, String> names = names();
        return bookings.myBookings(s).stream().map(b -> booking(b, names)).toArray(Booking[]::new);
    }

    @Override
    public Booking[] allBookings(String token, String date) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            Map<String, String> names = names();
            return bookings.bookingsOn(s, date).stream().map(b -> booking(b, names)).toArray(Booking[]::new);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }

    @Override
    public void saveRoom(String token, Room r) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            Models.Room m = new Models.Room();
            m.roomId = r.roomId;
            m.name = r.name;
            m.type = r.type;
            try {
                m.mode = Models.Mode.valueOf(r.bookingMode);
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new InvalidRequest("Mode de réservation invalide");
            }
            m.allowedCategories = new java.util.ArrayList<>(java.util.Arrays.asList(r.allowedCategories));
            m.capacity = r.capacity;
            m.equipment = r.equipment;
            m.description = r.description;
            m.open = r.open;
            bookings.saveRoom(s, m);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }

    @Override
    public RoomStat[] statistics(String token) throws NotAuthorized {
        SessionManager.Session s = session(token);
        try {
            bookings.requireAdmin(s);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        }
        Map<String, int[]> counts = new LinkedHashMap<>();
        Map<String, String> roomNames = new HashMap<>();
        for (Models.Room r : bookings.rooms()) {
            if (r.mode == Models.Mode.FREE) continue;
            counts.put(r.roomId, new int[2]);
            roomNames.put(r.roomId, r.name);
        }
        for (Models.Booking b : store.allBookings()) {
            int[] c = counts.computeIfAbsent(b.roomId, k -> new int[2]);
            if (b.status == Status.CANCELLED) c[1]++;
            else c[0]++;
        }
        return counts.entrySet().stream().map(e -> new RoomStat(e.getKey(),
            roomNames.getOrDefault(e.getKey(), e.getKey()), e.getValue()[0], e.getValue()[1])).toArray(RoomStat[]::new);
    }

    @Override
    public AuditEntry[] auditLog(String token, int limit) throws NotAuthorized {
        SessionManager.Session s = session(token);
        try {
            bookings.requireAdmin(s);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        }
        int n = Math.max(1, Math.min(limit, 500));
        return store.latestAudit(n).stream()
            .map(a -> new AuditEntry(a.time, nz(a.username), nz(a.action), nz(a.details))).toArray(AuditEntry[]::new);
    }

    @Override
    public void subscribe(String token, String listenerIor) throws NotAuthorized, InvalidRequest {
        SessionManager.Session s = session(token);
        try {
            notifier.subscribe(Validator.ior(listenerIor), s.username);
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        } catch (RuntimeException e) {
            throw new InvalidRequest("Référence du client inutilisable");
        }
    }

    // ---------------------------------------------------------------- helpers

    private SessionManager.Session session(String token) throws NotAuthorized {
        try {
            Validator.token(token);
        } catch (ValidationException e) {
            throw new NotAuthorized("Veuillez vous connecter");
        }
        return sessions.get(token).orElseThrow(() -> new NotAuthorized("Session expirée, veuillez vous reconnecter"));
    }

    private Map<String, String> names() {
        Map<String, String> m = new HashMap<>();
        for (Models.Room r : bookings.rooms()) m.put(r.roomId, r.name);
        return m;
    }

    private UserInfo userInfo(Models.User u) {
        return new UserInfo(u.username, nz(u.fullName), auth.decryptEmail(u), auth.decryptPhone(u), nz(u.category), nz(u.role));
    }

    private static Room room(Models.Room r) {
        return new Room(r.roomId, nz(r.name), nz(r.type), r.mode.name(), r.capacity, nz(r.equipment), nz(r.description),
            r.allowedCategories.toArray(new String[0]), r.open);
    }

    private Booking booking(Models.Booking b, Map<String, String> roomNames) {
        String fullName = store.user(b.username).map(u -> u.fullName).orElse(b.username);
        return new Booking(b.bookingId, b.roomId, roomNames.getOrDefault(b.roomId, b.roomId), b.date, b.slot,
            cfg.slotLabel(b.slot), b.seat, b.username, nz(fullName), b.participants, bookings.purposeOf(b), b.status.name(), b.createdAt);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static <T extends Exception> T internal(RuntimeException e, T replacement) {
        LOG.log(Level.WARNING, "Internal error", e);
        return replacement;
    }
}
