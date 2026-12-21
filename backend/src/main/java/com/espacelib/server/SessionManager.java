package com.espacelib.server;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Session tokens. After a successful login the client receives a random
 * 256-bit token that it sends with every CORBA call. The server keeps only
 * the SHA-256 hash of each token (a memory dump does not reveal usable tokens).
 * A session expires after N minutes without activity.
 *
 * Thread-safe: ConcurrentHashMap, called by many ORB threads at once.
 */
public final class SessionManager {

    public static final class Session {
        public final String username;
        public final String role;
        public final String category;
        volatile long expiresAt;

        Session(String username, String role, String category, long expiresAt) {
            this.username = username;
            this.role = role;
            this.category = category;
            this.expiresAt = expiresAt;
        }

        public boolean isAdmin() {
            return "ADMIN".equals(role);
        }

        public long expiresAt() {
            return expiresAt;
        }
    }

    private final SecureRandom rng = new SecureRandom();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private final long ttlMs;

    public SessionManager(int minutes) {
        this.ttlMs = minutes * 60_000L;
    }

    /** @return {token, session} */
    public Object[] create(String username, String role, String category) {
        byte[] raw = new byte[32];
        rng.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Session s = new Session(username, role, category, System.currentTimeMillis() + ttlMs);
        sessions.put(hash(token), s);
        return new Object[] {token, s};
    }

    /** Valid session for this token, with its expiry extended (sliding expiration). */
    public Optional<Session> get(String token) {
        if (token == null) return Optional.empty();
        String h = hash(token);
        Session s = sessions.get(h);
        if (s == null) return Optional.empty();
        long now = System.currentTimeMillis();
        if (s.expiresAt < now) {
            sessions.remove(h);
            return Optional.empty();
        }
        s.expiresAt = now + ttlMs;
        return Optional.of(s);
    }

    public void remove(String token) {
        if (token != null) sessions.remove(hash(token));
    }

    /** Called by the maintenance thread. @return number of expired sessions removed */
    public int cleanup() {
        long now = System.currentTimeMillis();
        int before = sessions.size();
        sessions.values().removeIf(s -> s.expiresAt < now);
        return before - sessions.size();
    }

    public int active() {
        return sessions.size();
    }

    private static String hash(String token) {
        try {
            return Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
