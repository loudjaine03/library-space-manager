package com.espacelib.server;

import com.espacelib.common.crypto.Aead;
import com.espacelib.server.store.Models.Enc;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.SecretKey;

/**
 * Field-level encryption of personal data in MongoDB with AES-256-GCM.
 *
 * Each value gets a fresh random nonce. The "context" (for example
 * "user.email|alice") is used as associated data: it binds the ciphertext to
 * its document and field, so copying an encrypted value into another
 * document or field is detected at decryption.
 */
public final class FieldCrypto {

    private final SecretKey key;

    public FieldCrypto(SecretKey key) {
        this.key = key;
    }

    public Enc seal(String plain, String context) {
        if (plain == null) return null;
        Aead.Sealed s = Aead.encrypt(key, plain.getBytes(StandardCharsets.UTF_8), context.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder e = Base64.getEncoder();
        return new Enc(e.encodeToString(s.nonce), e.encodeToString(s.ciphertext), e.encodeToString(s.tag));
    }

    /** @return the plaintext, or "[données illisibles]" if the value was tampered with. */
    public String open(Enc enc, String context) {
        if (enc == null) return "";
        try {
            Base64.Decoder d = Base64.getDecoder();
            byte[] p = Aead.decrypt(key, d.decode(enc.nonce), d.decode(enc.ciphertext), d.decode(enc.tag),
                context.getBytes(StandardCharsets.UTF_8));
            return new String(p, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return "[données illisibles]";
        }
    }
}
