package com.espacelib.common.crypto;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM authenticated encryption.
 *
 * GCM gives confidentiality AND integrity: if a single bit of the ciphertext,
 * the nonce or the associated data (AAD) is changed, decryption fails with
 * AEADBadTagException instead of returning garbage.
 *
 * A fresh random 96-bit nonce is generated for every encryption. A nonce must
 * never be reused with the same key.
 */
public final class Aead {

    public static final int KEY_BYTES = 32;   // AES-256
    public static final int NONCE_BYTES = 12; // 96-bit IV, recommended for GCM
    public static final int TAG_BYTES = 16;   // 128-bit authentication tag

    private static final SecureRandom RNG = new SecureRandom();

    private Aead() {}

    /** Result of an encryption: nonce + ciphertext + tag (kept separate for storage). */
    public static final class Sealed {
        public final byte[] nonce;
        public final byte[] ciphertext;
        public final byte[] tag;

        public Sealed(byte[] nonce, byte[] ciphertext, byte[] tag) {
            this.nonce = nonce;
            this.ciphertext = ciphertext;
            this.tag = tag;
        }

        /** ciphertext || tag, the layout javax.crypto expects. */
        public byte[] ciphertextWithTag() {
            byte[] out = Arrays.copyOf(ciphertext, ciphertext.length + tag.length);
            System.arraycopy(tag, 0, out, ciphertext.length, tag.length);
            return out;
        }
    }

    public static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    public static SecretKey newKey() {
        return key(randomBytes(KEY_BYTES));
    }

    public static SecretKey key(byte[] raw) {
        if (raw.length != KEY_BYTES) throw new IllegalArgumentException("AES-256 key must be 32 bytes");
        return new SecretKeySpec(raw, "AES");
    }

    public static Sealed encrypt(SecretKey key, byte[] plaintext, byte[] aad) {
        try {
            byte[] nonce = randomBytes(NONCE_BYTES);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
            if (aad != null) c.updateAAD(aad);
            byte[] out = c.doFinal(plaintext);
            int ctLen = out.length - TAG_BYTES;
            return new Sealed(nonce, Arrays.copyOfRange(out, 0, ctLen), Arrays.copyOfRange(out, ctLen, out.length));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM encryption failed", e);
        }
    }

    /** @throws GeneralSecurityException if the data was tampered with or the key is wrong */
    public static byte[] decrypt(SecretKey key, byte[] nonce, byte[] ciphertextWithTag, byte[] aad)
            throws GeneralSecurityException {
        if (nonce.length != NONCE_BYTES) throw new GeneralSecurityException("bad nonce length");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
        if (aad != null) c.updateAAD(aad);
        return c.doFinal(ciphertextWithTag);
    }

    public static byte[] decrypt(SecretKey key, byte[] nonce, byte[] ciphertext, byte[] tag, byte[] aad)
            throws GeneralSecurityException {
        return decrypt(key, nonce, new Sealed(nonce, ciphertext, tag).ciphertextWithTag(), aad);
    }
}
