package com.espacelib.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end encryption between two peers.
 *
 * Each peer owns a long-term X25519 key pair. To talk to User 1, Loudjaine computes
 *   shared = X25519(loudjainePrivate, user1Public)
 * and User 1 computes the same value with X25519(user1Private, loudjainePublic).
 * The shared secret is turned into an AES-256 key with HKDF-SHA256, and every
 * message is sealed with AES-256-GCM. Messages therefore travel through the
 * network (and through any CORBA infrastructure) already encrypted.
 *
 * Because only the two key owners can compute the key, a message that
 * decrypts correctly also proves who sent it (implicit authentication).
 */
public final class E2eCrypto {

    private static final byte[] HKDF_INFO = "espacelib-e2e-v1".getBytes(StandardCharsets.US_ASCII);

    private E2eCrypto() {}

    public static KeyPair generateKeyPair() {
        try {
            return KeyPairGenerator.getInstance("X25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("X25519 not available (Java 11+ required)", e);
        }
    }

    public static String encodePublicKey(PublicKey k) {
        return Base64.getEncoder().encodeToString(k.getEncoded());
    }

    public static PublicKey decodePublicKey(String b64) throws GeneralSecurityException {
        byte[] der;
        try {
            der = Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("public key is not Base64");
        }
        if (der.length < 32 || der.length > 64) throw new GeneralSecurityException("bad public key length");
        return KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(der));
    }

    /**
     * Self-certifying peer id: first 16 bytes of SHA-256(public key), hex.
     * A peer cannot claim someone else's id without owning their private key.
     */
    public static String peerIdFor(String publicKeyB64) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(publicKeyB64));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("bad public key", e);
        }
    }

    /** Short human-checkable fingerprint, e.g. "3F2A-91C0-77B4". */
    public static String fingerprint(String peerId) {
        String u = peerId.toUpperCase();
        return u.substring(0, 4) + "-" + u.substring(4, 8) + "-" + u.substring(8, 12);
    }

    /** Derives the conversation key shared by me and the other peer. */
    public static SecretKey conversationKey(PrivateKey mine, PublicKey theirs, String idA, String idB)
            throws GeneralSecurityException {
        KeyAgreement ka = KeyAgreement.getInstance("X25519");
        ka.init(mine);
        ka.doPhase(theirs, true);
        byte[] shared = ka.generateSecret();
        try {
            // Salt binds the key to the (sorted) pair of peer ids.
            String salt = idA.compareTo(idB) < 0 ? idA + ":" + idB : idB + ":" + idA;
            byte[] okm = hkdfSha256(shared, salt.getBytes(StandardCharsets.US_ASCII), HKDF_INFO, 32);
            return Aead.key(okm);
        } finally {
            Arrays.fill(shared, (byte) 0);
        }
    }

    /** Associated data authenticated together with each wire message. */
    public static byte[] wireAad(String messageId, String senderId, String recipientId, long timestamp) {
        return ("wire|" + messageId + "|" + senderId + "|" + recipientId + "|" + timestamp)
            .getBytes(StandardCharsets.US_ASCII);
    }

    /** RFC 5869 HKDF with HMAC-SHA256. */
    public static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int len) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[len];
        byte[] t = new byte[0];
        int pos = 0;
        for (int i = 1; pos < len; i++) {
            mac.update(t);
            mac.update(info);
            mac.update((byte) i);
            t = mac.doFinal();
            int n = Math.min(t.length, len - pos);
            System.arraycopy(t, 0, out, pos, n);
            pos += n;
        }
        return out;
    }
}
