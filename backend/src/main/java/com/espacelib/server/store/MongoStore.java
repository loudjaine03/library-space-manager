package com.espacelib.server.store;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.espacelib.server.store.Models.Audit;
import com.espacelib.server.store.Models.Booking;
import com.espacelib.server.store.Models.Enc;
import com.espacelib.server.store.Models.Room;
import com.espacelib.server.store.Models.Status;
import com.espacelib.server.store.Models.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.conversions.Bson;

/**
 * MongoDB storage of the booking server (database "espacelib").
 *
 * Collections:
 *   users      - accounts: Argon2id hash, e-mail and phone ENCRYPTED
 *   rooms      - the rooms of the médiathèque
 *   bookings   - reservations, purpose ENCRYPTED
 *   occupancy  - live number of people in the free-access spaces (sensors)
 *   audit_log  - who did what and when
 *
 * Concurrency safety net: a UNIQUE index on (roomId, date, slot, seat),
 * limited to active bookings, makes it impossible for MongoDB to store two
 * active bookings of the same room (or workstation) and slot, even if two
 * threads tried at the same time.
 */
public final class MongoStore implements Store {

    private final MongoClient client;
    private final MongoDatabase db;
    private final MongoCollection<Document> users;
    private final MongoCollection<Document> rooms;
    private final MongoCollection<Document> bookings;
    private final MongoCollection<Document> audit;
    private final MongoCollection<Document> occupancy;

    public MongoStore(String uri, String dbName) {
        client = MongoClients.create(uri);
        db = client.getDatabase(dbName);
        users = db.getCollection("users");
        rooms = db.getCollection("rooms");
        bookings = db.getCollection("bookings");
        audit = db.getCollection("audit_log");
        occupancy = db.getCollection("occupancy");
    }

    @Override
    public void init() {
        db.runCommand(new Document("ping", 1)); // fail fast if MongoDB is not running
        bookings.createIndex(Indexes.ascending("roomId", "date", "slot", "seat"),
            new IndexOptions().unique(true).name("one_active_booking_per_slot")
                .partialFilterExpression(Filters.eq("active", true)));
        bookings.createIndex(Indexes.ascending("username", "date"));
        bookings.createIndex(Indexes.ascending("date", "status"));
        audit.createIndex(Indexes.descending("time"));
    }

    // ------------------------------------------------------------------ users

    @Override
    public Optional<User> user(String username) {
        Document d = users.find(Filters.eq("_id", username)).first();
        return d == null ? Optional.empty() : Optional.of(toUser(d));
    }

    @Override
    public boolean insertUser(User u) {
        try {
            users.insertOne(userDoc(u));
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
            throw e;
        }
    }

    @Override
    public boolean hasUsers() {
        return users.find().limit(1).first() != null;
    }

    /** The exact document stored in "users". */
    public static Document userDoc(User u) {
        Document d = new Document("_id", u.username)
            .append("fullName", u.fullName)
            .append("email", encDoc(u.email))
            .append("category", u.category)
            .append("role", u.role)
            .append("passwordHash", u.passwordHash)
            .append("createdAt", u.createdAt);
        if (u.phone != null) d.append("phone", encDoc(u.phone));
        return d;
    }

    private static User toUser(Document d) {
        User u = new User();
        u.username = d.getString("_id");
        u.fullName = d.getString("fullName");
        u.email = toEnc((Document) d.get("email"));
        u.phone = toEnc((Document) d.get("phone"));
        u.category = d.getString("category");
        u.role = d.getString("role");
        u.passwordHash = d.getString("passwordHash");
        u.createdAt = num(d, "createdAt");
        return u;
    }

    // ------------------------------------------------------------------ rooms

    @Override
    public List<Room> rooms() {
        List<Room> out = new ArrayList<>();
        for (Document d : rooms.find().sort(Sorts.ascending("order", "name"))) out.add(toRoom(d));
        return out;
    }

    @Override
    public Optional<Room> room(String roomId) {
        Document d = rooms.find(Filters.eq("_id", roomId)).first();
        return d == null ? Optional.empty() : Optional.of(toRoom(d));
    }

    @Override
    public void saveRoom(Room r) {
        Document set = roomDoc(r);
        set.remove("_id");
        rooms.updateOne(Filters.eq("_id", r.roomId),
            new Document("$set", set).append("$setOnInsert", new Document("order", rooms.find().into(new ArrayList<>()).size())),
            new UpdateOptions().upsert(true));
    }

    public static Document roomDoc(Room r) {
        return new Document("_id", r.roomId)
            .append("name", r.name)
            .append("type", r.type)
            .append("bookingMode", r.mode.name())
            .append("allowedCategories", r.allowedCategories)
            .append("capacity", r.capacity)
            .append("equipment", r.equipment)
            .append("description", r.description)
            .append("open", r.open);
    }

    private static Room toRoom(Document d) {
        Room r = new Room();
        r.roomId = d.getString("_id");
        r.name = d.getString("name");
        r.type = d.getString("type");
        String mode = d.getString("bookingMode");
        r.mode = mode == null ? Models.Mode.WHOLE : Models.Mode.valueOf(mode);
        Object cats = d.get("allowedCategories");
        r.allowedCategories = new ArrayList<>();
        if (cats instanceof List) for (Object o : (List<?>) cats) r.allowedCategories.add(String.valueOf(o));
        r.capacity = (int) num(d, "capacity");
        r.equipment = d.getString("equipment");
        r.description = d.getString("description");
        r.open = Boolean.TRUE.equals(d.getBoolean("open"));
        return r;
    }

    // --------------------------------------------------------------- bookings

    @Override
    public boolean insertBooking(Booking b) {
        try {
            bookings.insertOne(bookingDoc(b));
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false; // slot already taken
            throw e;
        }
    }

    /** The exact document stored in "bookings". */
    public static Document bookingDoc(Booking b) {
        Document d = new Document("_id", b.bookingId)
            .append("roomId", b.roomId)
            .append("date", b.date)
            .append("slot", b.slot)
            .append("seat", b.seat)
            .append("username", b.username)
            .append("participants", b.participants)
            .append("purpose", encDoc(b.purpose))
            .append("status", b.status.name())
            .append("createdAt", b.createdAt)
            .append("updatedAt", b.updatedAt);
        if (b.active()) d.append("active", true);
        return d;
    }

    @Override
    public Optional<Booking> booking(String bookingId) {
        Document d = bookings.find(Filters.eq("_id", bookingId)).first();
        return d == null ? Optional.empty() : Optional.of(toBooking(d));
    }

    @Override
    public void updateStatus(String bookingId, Status status) {
        Document set = new Document("status", status.name()).append("updatedAt", System.currentTimeMillis());
        Document update = new Document("$set", set);
        if (status == Status.CANCELLED) update.append("$unset", new Document("active", "")); // frees the slot
        else set.append("active", true);
        bookings.updateOne(Filters.eq("_id", bookingId), update);
    }

    @Override
    public List<Booking> activeBookings(String roomId, String date) {
        return list(Filters.and(Filters.eq("roomId", roomId), Filters.eq("date", date), Filters.eq("active", true)),
            Sorts.ascending("slot"));
    }

    @Override
    public List<Booking> bookingsOfUser(String username) {
        return list(Filters.eq("username", username), Sorts.ascending("date", "slot"));
    }

    @Override
    public List<Booking> bookingsOnDate(String date) {
        return list(Filters.eq("date", date), Sorts.ascending("roomId", "slot"));
    }

    @Override
    public List<Booking> allBookings() {
        return list(new Document(), Sorts.ascending("date"));
    }

    @Override
    public int completePast(String today, int currentSlot) {
        Bson past = Filters.and(Filters.eq("status", Status.CONFIRMED.name()),
            Filters.or(Filters.lt("date", today), Filters.and(Filters.eq("date", today), Filters.lt("slot", currentSlot))));
        return (int) bookings.updateMany(past, new Document("$set",
            new Document("status", Status.COMPLETED.name()).append("updatedAt", System.currentTimeMillis())))
            .getModifiedCount();
    }

    private List<Booking> list(Bson filter, Bson sort) {
        List<Booking> out = new ArrayList<>();
        for (Document d : bookings.find(filter).sort(sort)) out.add(toBooking(d));
        return out;
    }

    private static Booking toBooking(Document d) {
        Booking b = new Booking();
        b.bookingId = d.getString("_id");
        b.roomId = d.getString("roomId");
        b.date = d.getString("date");
        b.slot = (int) num(d, "slot");
        b.seat = (int) num(d, "seat");
        b.username = d.getString("username");
        b.participants = (int) num(d, "participants");
        b.purpose = toEnc((Document) d.get("purpose"));
        b.status = Status.valueOf(d.getString("status"));
        b.createdAt = num(d, "createdAt");
        b.updatedAt = num(d, "updatedAt");
        return b;
    }

    // -------------------------------------------------------------- occupancy

    @Override
    public Optional<Models.Occupancy> occupancy(String zoneId) {
        Document d = occupancy.find(Filters.eq("_id", zoneId)).first();
        if (d == null) return Optional.empty();
        Models.Occupancy o = new Models.Occupancy();
        o.zoneId = zoneId;
        o.count = (int) num(d, "count");
        o.updatedAt = num(d, "updatedAt");
        o.sensorId = d.getString("sensorId");
        return Optional.of(o);
    }

    @Override
    public void saveOccupancy(Models.Occupancy o) {
        occupancy.updateOne(Filters.eq("_id", o.zoneId), new Document("$set", new Document("count", o.count)
            .append("updatedAt", o.updatedAt).append("sensorId", o.sensorId)), new UpdateOptions().upsert(true));
    }

    // ------------------------------------------------------------------ audit

    @Override
    public void audit(Audit a) {
        audit.insertOne(new Document("time", a.time).append("username", a.username)
            .append("action", a.action).append("details", a.details));
    }

    @Override
    public List<Audit> latestAudit(int limit) {
        List<Audit> out = new ArrayList<>();
        for (Document d : audit.find().sort(Sorts.descending("time")).limit(limit)) {
            Audit a = new Audit();
            a.time = num(d, "time");
            a.username = d.getString("username");
            a.action = d.getString("action");
            a.details = d.getString("details");
            out.add(a);
        }
        return out;
    }

    @Override
    public void close() {
        client.close();
    }

    // ---------------------------------------------------------------- helpers

    public static Document encDoc(Enc e) {
        if (e == null) return null;
        return new Document("alg", "AES-256-GCM").append("nonce", e.nonce)
            .append("ciphertext", e.ciphertext).append("tag", e.tag);
    }

    private static Enc toEnc(Document d) {
        return d == null ? null : new Enc(d.getString("nonce"), d.getString("ciphertext"), d.getString("tag"));
    }

    private static long num(Document d, String k) {
        Object v = d.get(k);
        return v == null ? 0 : ((Number) v).longValue();
    }
}
