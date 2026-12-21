package com.espacelib.server;

import com.espacelib.common.util.Validator;
import com.espacelib.common.util.Validator.ValidationException;
import com.espacelib.server.Errors.NotAuthorizedError;
import com.espacelib.server.Errors.SlotTakenError;
import com.espacelib.server.SessionManager.Session;
import com.espacelib.server.store.Models.Booking;
import com.espacelib.server.store.Models.Mode;
import com.espacelib.server.store.Models.Room;
import com.espacelib.server.store.Models.Status;
import com.espacelib.server.store.Store;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;

/**
 * Booking rules, privileges and concurrency control.
 *
 * Two kinds of bookable spaces:
 *   WHOLE : the whole room is booked (conference, multimedia, computer labs, meeting rooms);
 *   SEAT  : one workstation of the open-access computer room is booked.
 * FREE spaces (reading room, library) are not booked: see OccupancyService.
 *
 * PRIVILEGES: each room lists the user categories allowed to book it
 * (for example the conference room: teachers and staff only).
 *
 * THE CONCURRENCY PROBLEM: many clients book at the same moment; their CORBA
 * requests run on different ORB threads. Without care, two of them could see
 * the same slot (or workstation) as free and both succeed.
 *
 * THE SOLUTION (two layers):
 *  1. A lock per (room, date): "check if free -> insert" becomes atomic.
 *     Other rooms and other dates use other locks and stay parallel.
 *     A lock per user prevents one member from being in two places at the
 *     same hour. Locks are always taken in the same order (user, then room),
 *     so two threads can never deadlock.
 *  2. A unique index in MongoDB on (roomId, date, slot, seat) for active bookings.
 */
public final class BookingManager {

    private static final Logger LOG = Logger.getLogger(BookingManager.class.getName());

    private final Store store;
    private final ServerConfig cfg;
    private final FieldCrypto crypto;
    private final AuditService audit;
    private final Notifier notifier;
    private final Clock clock;

    private final ConcurrentHashMap<String, ReentrantLock> roomDayLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> userLocks = new ConcurrentHashMap<>();

    public final AtomicLong confirmedCount = new AtomicLong();
    public final AtomicLong refusedCount = new AtomicLong();

    /** State of one slot: free/taken, mine, past, and free workstations for SEAT rooms. */
    public static final class SlotState {
        public final boolean free, mine, past;
        public final int freeSeats, totalSeats;

        SlotState(boolean free, boolean mine, boolean past, int freeSeats, int totalSeats) {
            this.free = free;
            this.mine = mine;
            this.past = past;
            this.freeSeats = freeSeats;
            this.totalSeats = totalSeats;
        }
    }

    public BookingManager(Store store, ServerConfig cfg, FieldCrypto crypto, AuditService audit,
                          Notifier notifier, Clock clock) {
        this.store = store;
        this.cfg = cfg;
        this.crypto = crypto;
        this.audit = audit;
        this.notifier = notifier;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ queries

    public List<Room> rooms() {
        return store.rooms();
    }

    public Room room(String roomId) {
        Validator.roomId(roomId);
        return store.room(roomId).orElseThrow(() -> new ValidationException("Salle inconnue"));
    }

    private static Room bookable(Room r) {
        if (r.mode == Mode.FREE) throw new ValidationException("Cet espace est en accès libre : il ne se réserve pas");
        return r;
    }

    public List<SlotState> availability(Session s, String roomId, String date) {
        Room room = bookable(room(roomId));
        LocalDate d = Validator.date(date);
        List<Booking> active = store.activeBookings(roomId, date);
        List<SlotState> out = new ArrayList<>();
        for (int i = 0; i < cfg.slotCount; i++) {
            int taken = 0;
            boolean mine = false;
            for (Booking b : active) {
                if (b.slot != i) continue;
                taken++;
                if (b.username.equals(s.username)) mine = true;
            }
            if (room.mode == Mode.SEAT) {
                int free = Math.max(0, room.capacity - taken);
                out.add(new SlotState(free > 0, mine, isPast(d, i), free, room.capacity));
            } else {
                out.add(new SlotState(taken == 0, mine, isPast(d, i), 0, 0));
            }
        }
        return out;
    }

    /** Workstations of a SEAT room for one slot: {seat, free, mine}. */
    public List<int[]> seats(Session s, String roomId, String date, int slot) {
        Room room = bookable(room(roomId));
        if (room.mode != Mode.SEAT) throw new ValidationException("Cette salle se réserve en entier");
        Validator.date(date);
        Validator.slot(slot, cfg.slotCount);
        Map<Integer, String> taken = new java.util.HashMap<>();
        for (Booking b : store.activeBookings(roomId, date)) if (b.slot == slot) taken.put(b.seat, b.username);
        List<int[]> out = new ArrayList<>();
        for (int i = 1; i <= room.capacity; i++) {
            String who = taken.get(i);
            out.add(new int[] {i, who == null ? 1 : 0, s.username.equals(who) ? 1 : 0});
        }
        return out;
    }

    public List<Booking> myBookings(Session s) {
        return store.bookingsOfUser(s.username);
    }

    public List<Booking> bookingsOn(Session s, String date) {
        requireAdmin(s);
        Validator.date(date);
        return store.bookingsOnDate(date);
    }

    // ------------------------------------------------------------------ booking

    public Booking book(Session s, String roomId, String date, int slot, int seat, int participants, String purpose) {
        // 1. validation (outside any lock)
        Room room = bookable(room(roomId));
        LocalDate d = Validator.date(date);
        Validator.slot(slot, cfg.slotCount);
        LocalDate today = LocalDate.now(clock);
        if (d.isBefore(today) || d.isAfter(today.plusDays(cfg.maxDaysAhead))) {
            throw new ValidationException("Les réservations sont possibles de aujourd'hui à J+" + cfg.maxDaysAhead);
        }
        if (isPast(d, slot)) throw new ValidationException("Ce créneau est déjà passé");
        if (!room.open) throw new ValidationException("Cette salle est actuellement fermée");
        if (room.mode == Mode.SEAT) {
            participants = 1;
            if (seat < 0 || seat > room.capacity) throw new ValidationException("Numéro de poste invalide");
            purpose = Validator.text(purpose, Validator.MAX_PURPOSE, false, "Le motif");
            if (purpose.isEmpty()) purpose = "Travail sur poste informatique";
        } else {
            seat = 0;
            Validator.range(participants, 1, room.capacity, "Le nombre de participants");
            purpose = Validator.text(purpose, Validator.MAX_PURPOSE, true, "Le motif");
        }

        // 2. privileges
        if (!s.isAdmin() && !room.allowedCategories.contains(s.category)) {
            refusedCount.incrementAndGet();
            audit.log(s.username, "PRIVILEGE_DENIED", room.name);
            throw new NotAuthorizedError(room.name + " est réservée aux " + categoriesText(room.allowedCategories));
        }

        // 3. critical section: user lock, then room/day lock (always this order -> no deadlock)
        ReentrantLock userLock = userLocks.computeIfAbsent(s.username, k -> new ReentrantLock());
        ReentrantLock roomLock = roomDayLocks.computeIfAbsent(roomId + "|" + date, k -> new ReentrantLock(true));
        userLock.lock();
        try {
            roomLock.lock();
            try {
                Set<Integer> takenSeats = new HashSet<>();
                for (Booking b : store.activeBookings(roomId, date)) if (b.slot == slot) takenSeats.add(b.seat);
                if (room.mode == Mode.WHOLE) {
                    if (!takenSeats.isEmpty()) throw taken("Ce créneau vient d'être réservé par quelqu'un d'autre");
                } else {
                    if (seat == 0) { // first free workstation
                        for (int i = 1; i <= room.capacity && seat == 0; i++) if (!takenSeats.contains(i)) seat = i;
                        if (seat == 0) throw taken("Tous les postes sont déjà réservés pour ce créneau");
                    } else if (takenSeats.contains(seat)) {
                        throw taken("Le poste " + seat + " vient d'être réservé par quelqu'un d'autre");
                    }
                }
                if (!s.isAdmin()) {
                    int sameDay = 0;
                    for (Booking b : store.bookingsOfUser(s.username)) {
                        if (b.status != Status.CONFIRMED || !b.date.equals(date)) continue;
                        sameDay++;
                        if (b.slot == slot) {
                            refusedCount.incrementAndGet();
                            throw new ValidationException("Vous avez déjà une réservation à cette heure-là");
                        }
                    }
                    if (sameDay >= cfg.maxBookingsPerDay) {
                        refusedCount.incrementAndGet();
                        throw new ValidationException("Maximum " + cfg.maxBookingsPerDay + " réservations par jour");
                    }
                }
                Booking b = new Booking();
                b.bookingId = UUID.randomUUID().toString();
                b.roomId = roomId;
                b.date = date;
                b.slot = slot;
                b.seat = seat;
                b.username = s.username;
                b.participants = participants;
                b.purpose = crypto.seal(purpose, "booking.purpose|" + b.bookingId);
                b.status = Status.CONFIRMED;
                b.createdAt = b.updatedAt = System.currentTimeMillis();
                if (!store.insertBooking(b)) throw taken("Ce créneau vient d'être réservé par quelqu'un d'autre");
                confirmedCount.incrementAndGet();
                String where = room.name + (seat > 0 ? " poste " + seat : "");
                LOG.info("Booking confirmed: " + where + " " + date + " " + cfg.slotLabel(slot) + " by " + s.username);
                audit.log(s.username, "BOOK", where + " " + date + " " + cfg.slotLabel(slot));
                notifier.publish(roomId, date, slot, "BOOKED");
                return b;
            } finally {
                roomLock.unlock();
            }
        } finally {
            userLock.unlock();
        }
    }

    private SlotTakenError taken(String msg) {
        refusedCount.incrementAndGet();
        return new SlotTakenError(msg);
    }

    public void cancel(Session s, String bookingId) {
        Validator.bookingId(bookingId);
        Booking b = store.booking(bookingId).orElseThrow(() -> new ValidationException("Réservation introuvable"));
        if (!b.username.equals(s.username) && !s.isAdmin()) {
            audit.log(s.username, "CANCEL_DENIED", "réservation d'un autre utilisateur");
            throw new NotAuthorizedError("Vous ne pouvez annuler que vos propres réservations");
        }
        ReentrantLock roomLock = roomDayLocks.computeIfAbsent(b.roomId + "|" + b.date, k -> new ReentrantLock(true));
        roomLock.lock();
        try {
            Booking fresh = store.booking(bookingId).orElseThrow();
            if (fresh.status != Status.CONFIRMED) throw new ValidationException("Cette réservation n'est plus active");
            if (isPast(LocalDate.parse(fresh.date), fresh.slot) && !s.isAdmin()) {
                throw new ValidationException("Impossible d'annuler un créneau passé");
            }
            store.updateStatus(bookingId, Status.CANCELLED);
        } finally {
            roomLock.unlock();
        }
        LOG.info("Booking cancelled: " + bookingId.substring(0, 8) + " by " + s.username);
        audit.log(s.username, "CANCEL", b.roomId + (b.seat > 0 ? " poste " + b.seat : "") + " " + b.date + " " + cfg.slotLabel(b.slot));
        notifier.publish(b.roomId, b.date, b.slot, "FREED");
    }

    // ------------------------------------------------------------------ admin

    public void saveRoom(Session s, Room r) {
        requireAdmin(s);
        Validator.roomId(r.roomId);
        r.name = Validator.text(r.name, 60, true, "Le nom");
        if (!Validator.ROOM_TYPES.contains(r.type)) throw new ValidationException("Type de salle invalide");
        Validator.range(r.capacity, 1, 500, "La capacité");
        r.equipment = Validator.text(r.equipment, 200, false, "L'équipement");
        r.description = Validator.text(r.description, 300, false, "La description");
        for (String c : r.allowedCategories) Validator.category(c);
        if (r.mode != Mode.FREE && r.allowedCategories.isEmpty()) {
            throw new ValidationException("Choisissez au moins une catégorie autorisée à réserver");
        }
        if (r.mode == Mode.FREE) r.allowedCategories = new ArrayList<>();
        boolean existed = store.room(r.roomId).isPresent();
        store.saveRoom(r);
        audit.log(s.username, existed ? "ROOM_UPDATED" : "ROOM_CREATED", r.name + (r.open ? " (ouverte)" : " (fermée)"));
        notifier.publish(r.roomId, "", -1, "ROOM_CHANGED");
    }

    public String purposeOf(Booking b) {
        return crypto.open(b.purpose, "booking.purpose|" + b.bookingId);
    }

    public void requireAdmin(Session s) {
        if (!s.isAdmin()) {
            audit.log(s.username, "ADMIN_DENIED", "action réservée à l'administrateur");
            throw new NotAuthorizedError("Action réservée à l'administrateur");
        }
    }

    public boolean isPast(LocalDate d, int slot) {
        LocalDateTime start = d.atTime(cfg.openingHour + slot, 0);
        return !start.isAfter(LocalDateTime.now(clock));
    }

    public int completePast() {
        LocalDateTime now = LocalDateTime.now(clock);
        int currentSlot = now.getHour() - cfg.openingHour + 1;
        return store.completePast(now.toLocalDate().toString(), Math.max(0, currentSlot));
    }

    static String categoriesText(List<String> cats) {
        List<String> names = new ArrayList<>();
        if (cats.contains("STUDENT")) names.add("étudiants");
        if (cats.contains("TEACHER")) names.add("enseignants");
        if (cats.contains("STAFF")) names.add("membres du personnel");
        if (names.isEmpty()) return "administrateurs";
        if (names.size() == 1) return names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " et " + names.get(names.size() - 1);
    }
}
