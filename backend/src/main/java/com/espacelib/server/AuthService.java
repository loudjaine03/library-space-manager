package com.espacelib.server;

import com.espacelib.common.crypto.PasswordHasher;
import com.espacelib.common.crypto.SealedBox;
import com.espacelib.common.crypto.ServerKeys;
import com.espacelib.common.util.Validator;
import com.espacelib.common.util.Validator.ValidationException;
import com.espacelib.server.Errors.AuthFailedError;
import com.espacelib.server.store.Models.User;
import com.espacelib.server.store.Store;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Accounts and authentication.
 *
 * - Passwords arrive ENCRYPTED for the server (SealedBox), never in clear.
 * - They are stored only as Argon2id hashes.
 * - 5 failed logins lock the account for 60 s (brute-force protection).
 * - A sealed password is accepted only once and only if it is recent
 *   (replay protection).
 * - E-mail and phone are encrypted with AES-256-GCM before being stored.
 */
public final class AuthService {

    private static final Logger LOG = Logger.getLogger(AuthService.class.getName());
    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MS = 60_000;
    private static final long MAX_BLOB_AGE_MS = 120_000;

    private final Store store;
    private final ServerKeys keys;
    private final FieldCrypto crypto;
    private final PasswordHasher hasher;
    private final SessionManager sessions;
    private final AuditService audit;

    private static final class Failures {
        int count;
        long lockedUntil;
    }

    private final ConcurrentHashMap<String, Failures> failures = new ConcurrentHashMap<>();
    /** Hashes of sealed passwords already used, with their timestamp. */
    private final ConcurrentHashMap<String, Long> usedBlobs = new ConcurrentHashMap<>();

    public AuthService(Store store, ServerKeys keys, FieldCrypto crypto, PasswordHasher hasher,
                       SessionManager sessions, AuditService audit) {
        this.store = store;
        this.keys = keys;
        this.crypto = crypto;
        this.hasher = hasher;
        this.sessions = sessions;
        this.audit = audit;
    }

    public void register(String username, String fullName, String email, String phone, String category,
                         String sealedPassword) {
        Validator.username(username);
        fullName = Validator.fullName(fullName);
        email = Validator.email(email);
        phone = Validator.phone(phone);
        Validator.category(category);
        char[] pw = openSealed(username, sealedPassword);
        try {
            Validator.password(new String(pw));
            User u = new User();
            u.username = username;
            u.fullName = fullName;
            u.email = crypto.seal(email, "user.email|" + username);
            u.phone = phone.isEmpty() ? null : crypto.seal(phone, "user.phone|" + username);
            u.category = category;
            u.role = "MEMBER";
            u.passwordHash = hasher.hash(pw);
            u.createdAt = System.currentTimeMillis();
            if (!store.insertUser(u)) throw new ValidationException("Ce nom d'utilisateur existe déjà");
            audit.log(username, "REGISTER", "catégorie " + category);
            LOG.info("New member registered: " + username + " (" + category + ")");
        } finally {
            Arrays.fill(pw, '\0');
        }
    }

    /** Creates the first administrator account (first start of the server). */
    public void createAdmin(String username, char[] password) {
        User u = new User();
        u.username = username;
        u.fullName = "Administrateur";
        u.email = crypto.seal("admin@mediatheque.local", "user.email|" + username);
        u.category = "STAFF";
        u.role = "ADMIN";
        u.passwordHash = hasher.hash(password);
        u.createdAt = System.currentTimeMillis();
        store.insertUser(u);
        audit.log(username, "ADMIN_CREATED", "premier démarrage");
    }

    /** @return {token, session, user} */
    public Object[] login(String username, String sealedPassword) {
        try {
            Validator.username(username);
        } catch (ValidationException e) {
            throw new AuthFailedError("Identifiants incorrects");
        }
        Failures f = failures.computeIfAbsent(username, k -> new Failures());
        synchronized (f) {
            long now = System.currentTimeMillis();
            if (now < f.lockedUntil) {
                throw new AuthFailedError("Trop de tentatives. Réessayez dans " + ((f.lockedUntil - now) / 1000 + 1) + " s.");
            }
        }
        char[] pw;
        try {
            pw = openSealed(username, sealedPassword);
        } catch (ValidationException e) {
            throw new AuthFailedError(e.getMessage());
        }
        try {
            User u = store.user(username).orElse(null);
            boolean ok = u != null && PasswordHasher.verify(pw, u.passwordHash);
            synchronized (f) {
                if (!ok) {
                    if (++f.count >= MAX_FAILURES) {
                        f.lockedUntil = System.currentTimeMillis() + LOCK_MS;
                        f.count = 0;
                        audit.log(username, "ACCOUNT_LOCKED", MAX_FAILURES + " échecs de connexion");
                        LOG.warning("Account " + username + " locked for 60 s");
                    } else {
                        audit.log(username, "LOGIN_FAILED", "");
                    }
                    throw new AuthFailedError("Identifiants incorrects");
                }
                f.count = 0;
            }
            Object[] ts = sessions.create(u.username, u.role, u.category);
            audit.log(username, "LOGIN", u.role);
            return new Object[] {ts[0], ts[1], u};
        } finally {
            Arrays.fill(pw, '\0');
        }
    }

    /** Decrypts a sealed password and enforces freshness + single use. */
    private char[] openSealed(String username, String blob) {
        SealedBox.Opened o;
        try {
            o = SealedBox.open(keys.privateKey(), username, blob);
        } catch (GeneralSecurityException e) {
            throw new ValidationException("Mot de passe chiffré invalide");
        }
        long now = System.currentTimeMillis();
        if (Math.abs(now - o.timestamp) > MAX_BLOB_AGE_MS) {
            Arrays.fill(o.password, '\0');
            throw new ValidationException("Requête expirée, réessayez");
        }
        if (usedBlobs.putIfAbsent(digest(blob), now) != null) {
            Arrays.fill(o.password, '\0');
            audit.log(username, "REPLAY_BLOCKED", "mot de passe chiffré réutilisé");
            throw new ValidationException("Requête déjà utilisée (rejeu refusé)");
        }
        return o.password;
    }

    public String decryptEmail(User u) {
        return crypto.open(u.email, "user.email|" + u.username);
    }

    public String decryptPhone(User u) {
        return u.phone == null ? "" : crypto.open(u.phone, "user.phone|" + u.username);
    }

    /** Maintenance: forget old replay-cache entries. */
    public int cleanupReplayCache() {
        long limit = System.currentTimeMillis() - 2 * MAX_BLOB_AGE_MS;
        int before = usedBlobs.size();
        usedBlobs.values().removeIf(t -> t < limit);
        return before - usedBlobs.size();
    }

    private static String digest(String s) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
