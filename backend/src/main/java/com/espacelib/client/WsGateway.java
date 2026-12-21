package com.espacelib.client;

import EspaceIDL.AuditEntry;
import EspaceIDL.AuthFailed;
import EspaceIDL.Booking;
import EspaceIDL.BookingService;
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
import com.espacelib.common.crypto.SealedBox;
import com.espacelib.common.util.Json;
import com.espacelib.common.util.Threads;
import com.espacelib.common.util.Validator.ValidationException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bson.Document;
import org.java_websocket.WebSocket;
import org.java_websocket.drafts.Draft;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.framing.CloseFrame;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;

/**
 * Bridge between the browser (WebSocket, JSON) and the booking server (CORBA).
 *
 * Each browser tab is one session with its own server token. Every command
 * becomes a remote CORBA call on the BookingService stub, executed on a
 * worker thread so the WebSocket thread is never blocked.
 *
 * Security: listens on 127.0.0.1 only, refuses foreign web origins, and
 * encrypts passwords for the server (SealedBox) before they leave this
 * computer.
 */
public final class WsGateway extends WebSocketServer {

    private static final Logger LOG = Logger.getLogger(WsGateway.class.getName());

    private final ServerConnection server;
    private final Set<String> allowedOrigins;
    private final Map<WebSocket, Tab> tabs = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(8, Threads.named("ws-cmd", true));
    private volatile String listenerIor;

    private static final class Tab {
        volatile String token;
        volatile String username;
        volatile String role;
    }

    public WsGateway(int port, ServerConnection server, Set<String> allowedOrigins) {
        super(new InetSocketAddress("127.0.0.1", port));
        this.server = server;
        this.allowedOrigins = allowedOrigins;
        setReuseAddr(true);
    }

    public void setListenerIor(String ior) {
        this.listenerIor = ior;
    }

    @Override
    public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(WebSocket conn, Draft draft,
            ClientHandshake request) throws InvalidDataException {
        String origin = request.getFieldValue("Origin");
        if (origin != null && !origin.isEmpty() && !allowedOrigins.contains(origin)) {
            LOG.warning("Rejected WebSocket from origin " + origin);
            throw new InvalidDataException(CloseFrame.POLICY_VALIDATION, "origin not allowed");
        }
        return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request);
    }

    @Override
    public void onStart() {
        LOG.info("WebSocket gateway on ws://127.0.0.1:" + getPort());
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake hs) {
        tabs.put(conn, new Tab());
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        tabs.remove(conn);
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        LOG.log(Level.FINE, "WebSocket error", ex);
    }

    @Override
    public void onMessage(WebSocket conn, String raw) {
        Tab t = tabs.get(conn);
        if (t == null) return;
        if (raw.length() > 32 * 1024) {
            conn.close(1009, "too big");
            return;
        }
        workers.execute(() -> handle(conn, t, raw));
    }

    /** Server push (CORBA callback) -> every logged-in browser tab. */
    public void broadcast(Document event) {
        String json = Json.write(event);
        for (Map.Entry<WebSocket, Tab> e : tabs.entrySet()) {
            if (e.getValue().token != null && e.getKey().isOpen()) {
                try {
                    e.getKey().send(json);
                } catch (RuntimeException ignored) {
                    // closed meanwhile
                }
            }
        }
    }

    private void handle(WebSocket conn, Tab t, String raw) {
        Object id = null;
        try {
            Document q = Json.parse(raw);
            id = q.get("id");
            String type = str(q, "type");
            BookingService s = server.stub();
            Document r;
            switch (type) {
                case "info": {
                    ServerInfo i = server.info();
                    r = new Document("type", "info").append("name", i.name).append("openingHour", i.openingHour)
                        .append("slotCount", i.slotCount).append("maxDaysAhead", i.maxDaysAhead);
                    break;
                }
                case "register": {
                    String u = str(q, "username");
                    s.registerMember(u, str(q, "fullName"), str(q, "email"), str(q, "phone"), str(q, "category"),
                        SealedBox.seal(server.info().publicKey, u, str(q, "password")));
                    r = new Document("type", "registered");
                    break;
                }
                case "login": {
                    String u = str(q, "username");
                    Session session = s.login(u, SealedBox.seal(server.info().publicKey, u, str(q, "password")));
                    t.token = session.token;
                    t.username = session.user.username;
                    t.role = session.user.role;
                    if (listenerIor != null) s.subscribe(session.token, listenerIor); // live updates
                    r = new Document("type", "session").append("user", new Document("username", session.user.username)
                        .append("fullName", session.user.fullName).append("email", session.user.email)
                        .append("phone", session.user.phone).append("category", session.user.category)
                        .append("role", session.user.role));
                    break;
                }
                case "logout":
                    if (t.token != null) s.logout(t.token);
                    t.token = null;
                    r = new Document("type", "loggedOut");
                    break;
                case "rooms": {
                    List<Document> rooms = new ArrayList<>();
                    for (Room x : s.listRooms(tok(t))) rooms.add(room(x));
                    r = new Document("type", "rooms").append("rooms", rooms);
                    break;
                }
                case "availability": {
                    List<Document> slots = new ArrayList<>();
                    for (Slot x : s.getAvailability(tok(t), str(q, "roomId"), str(q, "date"))) {
                        slots.add(new Document("slot", x.slot).append("label", x.label).append("free", x.free)
                            .append("mine", x.mine).append("past", x.past)
                            .append("freeSeats", x.freeSeats).append("totalSeats", x.totalSeats));
                    }
                    r = new Document("type", "availability").append("roomId", str(q, "roomId"))
                        .append("date", str(q, "date")).append("slots", slots);
                    break;
                }
                case "seats": {
                    List<Document> seats = new ArrayList<>();
                    for (Seat x : s.getSeats(tok(t), str(q, "roomId"), str(q, "date"), num(q, "slot"))) {
                        seats.add(new Document("seat", x.seat).append("free", x.free).append("mine", x.mine));
                    }
                    r = new Document("type", "seats").append("seats", seats);
                    break;
                }
                case "occupancy": {
                    List<Document> zones = new ArrayList<>();
                    for (Zone z : s.getOccupancy(tok(t))) {
                        zones.add(new Document("zoneId", z.zoneId).append("name", z.name).append("capacity", z.capacity)
                            .append("count", z.count).append("updatedAt", z.updatedAt).append("sensorId", z.sensorId));
                    }
                    r = new Document("type", "zones").append("zones", zones);
                    break;
                }
                case "book":
                    r = new Document("type", "booked").append("booking", booking(s.bookRoom(tok(t), str(q, "roomId"),
                        str(q, "date"), num(q, "slot"), q.get("seat") == null ? 0 : num(q, "seat"),
                        num(q, "participants"), str(q, "purpose"))));
                    break;
                case "cancel":
                    s.cancelBooking(tok(t), str(q, "bookingId"));
                    r = new Document("type", "cancelled");
                    break;
                case "myBookings":
                    r = new Document("type", "bookings").append("bookings", bookings(s.myBookings(tok(t))));
                    break;
                case "allBookings":
                    r = new Document("type", "bookings").append("bookings", bookings(s.allBookings(tok(t), str(q, "date"))));
                    break;
                case "saveRoom": {
                    Document x = (Document) q.get("room");
                    if (x == null) throw new ValidationException("Salle manquante");
                    List<String> cats = new ArrayList<>();
                    Object c = x.get("allowedCategories");
                    if (c instanceof List) for (Object o : (List<?>) c) cats.add(String.valueOf(o));
                    s.saveRoom(tok(t), new Room(str(x, "roomId"), str(x, "name"), str(x, "type"), str(x, "bookingMode"),
                        num(x, "capacity"), str(x, "equipment"), str(x, "description"), cats.toArray(new String[0]),
                        Boolean.TRUE.equals(x.getBoolean("open"))));
                    r = new Document("type", "roomSaved");
                    break;
                }
                case "stats": {
                    List<Document> stats = new ArrayList<>();
                    for (RoomStat x : s.statistics(tok(t))) {
                        stats.add(new Document("roomId", x.roomId).append("roomName", x.roomName)
                            .append("confirmed", x.confirmed).append("cancelled", x.cancelled));
                    }
                    r = new Document("type", "stats").append("stats", stats);
                    break;
                }
                case "audit": {
                    List<Document> log = new ArrayList<>();
                    for (AuditEntry x : s.auditLog(tok(t), num(q, "limit"))) {
                        log.add(new Document("time", x.time).append("username", x.username)
                            .append("action", x.action).append("details", x.details));
                    }
                    r = new Document("type", "audit").append("entries", log);
                    break;
                }
                case "stressTest": {
                    if (!"ADMIN".equals(t.role)) throw new NotAuthorized("Action réservée à l'administrateur");
                    int threads = Math.max(2, Math.min(200, num(q, "threads")));
                    LOG.info("Stress test: " + threads + " simultaneous requests for the same slot");
                    r = StressTester.run(s, tok(t), str(q, "roomId"), str(q, "date"), num(q, "slot"),
                        q.get("seat") == null ? 0 : num(q, "seat"), threads);
                    LOG.info("Stress test result: " + r.getInteger("success") + " success, "
                        + r.getInteger("slotTaken") + " refused (SlotTaken)");
                    break;
                }
                default:
                    throw new ValidationException("Commande inconnue");
            }
            reply(conn, id, r);
        } catch (SlotTaken e) {
            reply(conn, id, error("SLOT_TAKEN", e.reason));
        } catch (NotAuthorized e) {
            if (e.reason != null && e.reason.startsWith("Session")) t.token = null;
            reply(conn, id, error("NOT_AUTHORIZED", e.reason));
        } catch (InvalidRequest e) {
            reply(conn, id, error("INVALID", e.reason));
        } catch (AuthFailed e) {
            reply(conn, id, error("AUTH_FAILED", e.reason));
        } catch (ValidationException e) {
            reply(conn, id, error("INVALID", e.getMessage()));
        } catch (org.omg.CORBA.SystemException e) {
            // COMM_FAILURE, TRANSIENT, OBJECT_NOT_EXIST...: server down or restarted
            server.reset();
            LOG.warning("Server unreachable: " + e);
            reply(conn, id, error("SERVER_DOWN", "Serveur de réservation injoignable. Réessayez dans un instant."));
        } catch (Exception e) {
            server.reset();
            LOG.log(Level.WARNING, "Command failed", e);
            reply(conn, id, error("SERVER_DOWN", "Serveur de réservation injoignable (" + e.getClass().getSimpleName() + ")"));
        }
    }

    private static String tok(Tab t) throws NotAuthorized {
        if (t.token == null) throw new NotAuthorized("Veuillez vous connecter");
        return t.token;
    }

    private static Document room(Room x) {
        return new Document("roomId", x.roomId).append("name", x.name).append("type", x.type)
            .append("bookingMode", x.bookingMode).append("allowedCategories", java.util.Arrays.asList(x.allowedCategories))
            .append("capacity", x.capacity).append("equipment", x.equipment)
            .append("description", x.description).append("open", x.open);
    }

    private static List<Document> bookings(Booking[] arr) {
        List<Document> out = new ArrayList<>();
        for (Booking b : arr) out.add(booking(b));
        return out;
    }

    private static Document booking(Booking b) {
        return new Document("bookingId", b.bookingId).append("roomId", b.roomId).append("roomName", b.roomName)
            .append("date", b.date).append("slot", b.slot).append("slotLabel", b.slotLabel).append("seat", b.seat)
            .append("username", b.username).append("fullName", b.fullName).append("participants", b.participants)
            .append("purpose", b.purpose).append("status", b.status).append("createdAt", b.createdAt);
    }

    private static Document error(String code, String msg) {
        return new Document("type", "error").append("code", code).append("message", msg == null ? "Erreur" : msg);
    }

    private static String str(Document d, String k) {
        Object v = d.get(k);
        return v == null ? "" : v.toString();
    }

    private static int num(Document d, String k) {
        Object v = d.get(k);
        if (v instanceof Number) return ((Number) v).intValue();
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            throw new ValidationException("Nombre invalide : " + k);
        }
    }

    private void reply(WebSocket conn, Object id, Document d) {
        if (id != null) d.append("id", id);
        if (conn.isOpen()) {
            try {
                conn.send(Json.write(d));
            } catch (RuntimeException ignored) {
                // closed meanwhile
            }
        }
    }

    public void shutdown() {
        Threads.shutdown(workers, 1000);
        try {
            stop(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
