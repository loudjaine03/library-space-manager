package com.espacelib.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;
import javax.crypto.KeyAgreement;
import javax.crypto.SecretKey;

/**
 * Encrypts a password for the server, so it never travels in clear over the
 * network (IIOP itself is not encrypted).
 *
 * The client creates a fresh (ephemeral) X25519 key pair, agrees on a secret
 * with the server's public key, derives an AES-256 key with HKDF and encrypts
 * "timestamp:password" with AES-256-GCM. Only the server, which owns the
 * matching private key, can open it. The timestamp lets the server refuse
 * old (replayed) blobs.
 *
 * Format: base64(ephemeralPublicKey) . base64(nonce) . base64(ciphertext+tag)
 */
public final class SealedBox {

    private static final byte[] INFO = "espacelib-login-v1".getBytes(StandardCharsets.US_ASCII);

    private SealedBox() {}

    public static String seal(String serverPublicKeyB64, String username, String password) {
        try {
            PublicKey server = E2eCrypto.decodePublicKey(serverPublicKeyB64);
            KeyPair eph = E2eCrypto.generateKeyPair();
            SecretKey key = derive(eph.getPrivate(), server, eph.getPublic().getEncoded());
            String payload = System.currentTimeMillis() + ":" + password;
            Aead.Sealed s = Aead.encrypt(key, payload.getBytes(StandardCharsets.UTF_8), aad(username));
            Base64.Encoder e = Base64.getEncoder();
            return e.encodeToString(eph.getPublic().getEncoded()) + "." + e.encodeToString(s.nonce) + "."
                + e.encodeToString(s.ciphertextWithTag());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot encrypt password", e);
        }
    }

    /** Result of opening a sealed password: when it was sealed and the password. */
    public static final class Opened {
        public final long timestamp;
        public final char[] password;

        Opened(long timestamp, char[] password) {
            this.timestamp = timestamp;
            this.password = password;
        }
    }

    public static Opened open(PrivateKey serverPrivate, String username, String blob) throws GeneralSecurityException {
        if (blob == null || blob.length() > 2048) throw new GeneralSecurityException("bad blob");
        String[] parts = blob.split("\\.");
        if (parts.length != 3) throw new GeneralSecurityException("bad blob");
        Base64.Decoder d = Base64.getDecoder();
        byte[] ephDer, nonce, ct;
        try {
            ephDer = d.decode(parts[0]);
            nonce = d.decode(parts[1]);
            ct = d.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("bad base64");
        }
        PublicKey eph = E2eCrypto.decodePublicKey(parts[0]);
        SecretKey key = derive(serverPrivate, eph, ephDer);
        byte[] plain = Aead.decrypt(key, nonce, ct, aad(username));
        String s = new String(plain, StandardCharsets.UTF_8);
        java.util.Arrays.fill(plain, (byte) 0);
        int colon = s.indexOf(':');
        if (colon <= 0) throw new GeneralSecurityException("bad payload");
        long ts;
        try {
            ts = Long.parseLong(s.substring(0, colon));
        } catch (NumberFormatException e) {
            throw new GeneralSecurityException("bad payload");
        }
        return new Opened(ts, s.substring(colon + 1).toCharArray());
    }

    private static SecretKey derive(PrivateKey mine, PublicKey theirs, byte[] salt) throws GeneralSecurityException {
        KeyAgreement ka = KeyAgreement.getInstance("X25519");
        ka.init(mine);
        ka.doPhase(theirs, true);
        byte[] shared = ka.generateSecret();
        try {
            return Aead.key(E2eCrypto.hkdfSha256(shared, salt, INFO, 32));
        } finally {
            java.util.Arrays.fill(shared, (byte) 0);
        }
    }

    private static byte[] aad(String username) {
        return ("login|" + username).getBytes(StandardCharsets.UTF_8);
    }
}
