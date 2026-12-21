package com.espacelib.server.store;

import com.espacelib.server.store.Models.Audit;
import com.espacelib.server.store.Models.Booking;
import com.espacelib.server.store.Models.Room;
import com.espacelib.server.store.Models.Status;
import com.espacelib.server.store.Models.User;
import java.util.List;
import java.util.Optional;

/**
 * Persistence of the booking server. Implementations must be thread-safe:
 * they are called concurrently by the ORB's request threads and by the
 * background threads.
 */
public interface Store extends AutoCloseable {

    void init();

    // users
    Optional<User> user(String username);

    /** @return false if the username already exists */
    boolean insertUser(User u);

    boolean hasUsers();

    // rooms
    List<Room> rooms();

    Optional<Room> room(String roomId);

    void saveRoom(Room r);

    // bookings
    /**
     * Inserts a booking. The store itself guarantees that two ACTIVE bookings
     * can never exist for the same room, date, slot and seat (unique index).
     * @return false if the slot is already taken
     */
    boolean insertBooking(Booking b);

    Optional<Booking> booking(String bookingId);

    void updateStatus(String bookingId, Status status);

    /** Active bookings of a room on a date. */
    List<Booking> activeBookings(String roomId, String date);

    List<Booking> bookingsOfUser(String username);

    List<Booking> bookingsOnDate(String date);

    List<Booking> allBookings();

    /** Marks confirmed bookings that are over as COMPLETED. @return how many */
    int completePast(String today, int currentSlot);

    // occupancy of free-access spaces
    java.util.Optional<Models.Occupancy> occupancy(String zoneId);

    void saveOccupancy(Models.Occupancy o);

    // audit log
    void audit(Audit a);

    List<Audit> latestAudit(int limit);

    @Override
    void close();
}
