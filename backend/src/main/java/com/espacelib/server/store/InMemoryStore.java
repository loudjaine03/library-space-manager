package com.espacelib.server.store;

import com.espacelib.server.store.Models.Audit;
import com.espacelib.server.store.Models.Booking;
import com.espacelib.server.store.Models.Room;
import com.espacelib.server.store.Models.Status;
import com.espacelib.server.store.Models.User;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Non-persistent store for tests and for "--storage memory". All methods are
 * synchronized, which also enforces the "one active booking per slot" rule.
 */
public final class InMemoryStore implements Store {

    private final Map<String, User> users = new LinkedHashMap<>();
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Map<String, Booking> bookings = new LinkedHashMap<>();
    private final List<Audit> audit = new ArrayList<>();
    private final Map<String, Models.Occupancy> occupancy = new LinkedHashMap<>();

    @Override
    public void init() {}

    @Override
    public synchronized Optional<User> user(String username) {
        return Optional.ofNullable(users.get(username));
    }

    @Override
    public synchronized boolean insertUser(User u) {
        if (users.containsKey(u.username)) return false;
        users.put(u.username, u);
        return true;
    }

    @Override
    public synchronized boolean hasUsers() {
        return !users.isEmpty();
    }

    @Override
    public synchronized List<Room> rooms() {
        return new ArrayList<>(rooms.values());
    }

    @Override
    public synchronized Optional<Room> room(String roomId) {
        return Optional.ofNullable(rooms.get(roomId));
    }

    @Override
    public synchronized void saveRoom(Room r) {
        rooms.put(r.roomId, r);
    }

    @Override
    public synchronized boolean insertBooking(Booking b) {
        for (Booking x : bookings.values()) {
            if (x.active() && x.roomId.equals(b.roomId) && x.date.equals(b.date) && x.slot == b.slot && x.seat == b.seat) return false;
        }
        bookings.put(b.bookingId, b);
        return true;
    }

    @Override
    public synchronized Optional<Booking> booking(String bookingId) {
        return Optional.ofNullable(bookings.get(bookingId));
    }

    @Override
    public synchronized void updateStatus(String bookingId, Status status) {
        Booking b = bookings.get(bookingId);
        if (b != null) {
            b.status = status;
            b.updatedAt = System.currentTimeMillis();
        }
    }

    @Override
    public synchronized List<Booking> activeBookings(String roomId, String date) {
        return bookings.values().stream()
            .filter(b -> b.active() && b.roomId.equals(roomId) && b.date.equals(date))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<Booking> bookingsOfUser(String username) {
        return bookings.values().stream().filter(b -> b.username.equals(username))
            .sorted(Comparator.comparing((Booking b) -> b.date).thenComparingInt(b -> b.slot))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<Booking> bookingsOnDate(String date) {
        return bookings.values().stream().filter(b -> b.date.equals(date))
            .sorted(Comparator.comparing((Booking b) -> b.roomId).thenComparingInt(b -> b.slot))
            .collect(Collectors.toList());
    }

    @Override
    public synchronized List<Booking> allBookings() {
        return new ArrayList<>(bookings.values());
    }

    @Override
    public synchronized int completePast(String today, int currentSlot) {
        int n = 0;
        for (Booking b : bookings.values()) {
            if (b.status == Status.CONFIRMED
                    && (b.date.compareTo(today) < 0 || (b.date.equals(today) && b.slot < currentSlot))) {
                b.status = Status.COMPLETED;
                n++;
            }
        }
        return n;
    }

    @Override
    public synchronized Optional<Models.Occupancy> occupancy(String zoneId) {
        return Optional.ofNullable(occupancy.get(zoneId));
    }

    @Override
    public synchronized void saveOccupancy(Models.Occupancy o) {
        occupancy.put(o.zoneId, o);
    }

    @Override
    public synchronized void audit(Audit a) {
        audit.add(a);
    }

    @Override
    public synchronized List<Audit> latestAudit(int limit) {
        List<Audit> out = new ArrayList<>();
        for (int i = audit.size() - 1; i >= 0 && out.size() < limit; i--) out.add(audit.get(i));
        return out;
    }

    @Override
    public void close() {}
}
