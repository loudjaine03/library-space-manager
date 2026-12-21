package com.espacelib.server.store;

/** Data stored in MongoDB by the booking server. */
public final class Models {

    private Models() {}

    /** An encrypted value: AES-256-GCM nonce, ciphertext and authentication tag (Base64). */
    public static final class Enc {
        public String nonce;
        public String ciphertext;
        public String tag;

        public Enc() {}

        public Enc(String nonce, String ciphertext, String tag) {
            this.nonce = nonce;
            this.ciphertext = ciphertext;
            this.tag = tag;
        }
    }

    public static final class User {
        public String username;
        public String fullName;
        public Enc email;          // personal data: encrypted
        public Enc phone;          // personal data: encrypted (may be null)
        public String category;    // STUDENT, TEACHER, STAFF
        public String role;        // MEMBER, ADMIN
        public String passwordHash; // Argon2id, PHC format
        public long createdAt;
    }

    /** WHOLE = the whole room is booked, SEAT = one workstation, FREE = free access (no booking). */
    public enum Mode { WHOLE, SEAT, FREE }

    public static final class Room {
        public String roomId;
        public String name;
        public String type;
        public Mode mode = Mode.WHOLE;
        /** Privileges: user categories allowed to book this room (STUDENT, TEACHER, STAFF). */
        public java.util.List<String> allowedCategories = new java.util.ArrayList<>();
        /** People (WHOLE, FREE) or number of workstations (SEAT). */
        public int capacity;
        public String equipment;
        public String description;
        public boolean open;
    }

    public enum Status { CONFIRMED, CANCELLED, COMPLETED }

    public static final class Booking {
        public String bookingId;
        public String roomId;
        public String date;        // YYYY-MM-DD
        public int slot;
        /** 0 = whole room, otherwise the workstation number. */
        public int seat;
        public String username;
        public int participants;
        public Enc purpose;        // encrypted
        public Status status;
        public long createdAt;
        public long updatedAt;

        /** A slot is occupied while the booking is confirmed or completed. */
        public boolean active() {
            return status == Status.CONFIRMED || status == Status.COMPLETED;
        }
    }

    /** Live occupancy of a free-access space, measured by a people-counting sensor. */
    public static final class Occupancy {
        public String zoneId;
        public int count;
        public long updatedAt;
        public String sensorId;
    }

    public static final class Audit {
        public long time;
        public String username;
        public String action;
        public String details;

        public Audit() {}

        public Audit(String username, String action, String details) {
            this.time = System.currentTimeMillis();
            this.username = username;
            this.action = action;
            this.details = details;
        }
    }
}
