package com.espacelib;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.espacelib.common.crypto.Aead;
import com.espacelib.common.crypto.KeyStoreManager;
import com.espacelib.common.crypto.PasswordHasher;
import com.espacelib.common.crypto.SealedBox;
import com.espacelib.common.crypto.ServerKeys;
import com.espacelib.common.util.Validator;
import com.espacelib.server.FieldCrypto;
import com.espacelib.server.store.Models.Enc;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import org.junit.jupiter.api.Test;

class SecurityTest {

    private static final PasswordHasher FAST = new PasswordHasher(1024, 1, 1);

    @Test
    void aesGcmRoundTripAndTamperDetection() throws Exception {
        var k = Aead.newKey();
        Aead.Sealed s = Aead.encrypt(k, "Salle informatique 1".getBytes(StandardCharsets.UTF_8), "ctx".getBytes());
        assertEquals("Salle informatique 1",
            new String(Aead.decrypt(k, s.nonce, s.ciphertext, s.tag, "ctx".getBytes()), StandardCharsets.UTF_8));
        s.ciphertext[0] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> Aead.decrypt(k, s.nonce, s.ciphertext, s.tag, "ctx".getBytes()));
    }

    @Test
    void fieldEncryptionIsBoundToItsContext() {
        FieldCrypto fc = new FieldCrypto(Aead.newKey());
        Enc e = fc.seal("user1@univ.dz", "user.email|user1");
        assertFalse(e.ciphertext.contains("user1"));
        assertEquals("user1@univ.dz", fc.open(e, "user.email|user1"));
        // the same ciphertext copied into another user's document is detected
        assertEquals("[données illisibles]", fc.open(e, "user.email|user2"));
    }

    @Test
    void argon2idHashing() {
        String h = FAST.hash("motdepasse1".toCharArray());
        assertTrue(h.startsWith("$argon2id$"));
        assertTrue(PasswordHasher.verify("motdepasse1".toCharArray(), h));
        assertFalse(PasswordHasher.verify("motdepasse2".toCharArray(), h));
    }

    @Test
    void sealedPasswordOnlyOpensWithServerKeyAndRightUser() throws Exception {
        Path dir = Files.createTempDirectory("ks");
        ServerKeys keys = new KeyStoreManager(dir, FAST).create("master-pass1".toCharArray());
        String blob = SealedBox.seal(keys.publicKeyB64, "user1", "secret123");
        assertFalse(blob.contains("secret123"));
        SealedBox.Opened o = SealedBox.open(keys.privateKey(), "user1", blob);
        assertArrayEquals("secret123".toCharArray(), o.password);
        assertThrows(GeneralSecurityException.class, () -> SealedBox.open(keys.privateKey(), "user2", blob));
        ServerKeys other = new KeyStoreManager(Files.createTempDirectory("ks2"), FAST).create("master-pass2".toCharArray());
        assertThrows(GeneralSecurityException.class, () -> SealedBox.open(other.privateKey(), "user1", blob));
    }

    @Test
    void keyStoreNeedsTheMasterPassword() throws Exception {
        Path dir = Files.createTempDirectory("ks");
        KeyStoreManager ks = new KeyStoreManager(dir, FAST);
        ServerKeys a = ks.create("master-pass1".toCharArray());
        ServerKeys b = ks.unlock("master-pass1".toCharArray());
        assertArrayEquals(a.dataKey().getEncoded(), b.dataKey().getEncoded());
        assertThrows(GeneralSecurityException.class, () -> ks.unlock("wrong-pass1".toCharArray()));
        String file = new String(Files.readAllBytes(dir.resolve("keystore.json")), StandardCharsets.UTF_8);
        assertFalse(file.contains("master-pass1"));
    }

    @Test
    void validation() {
        assertThrows(Validator.ValidationException.class, () -> Validator.username("A"));
        assertThrows(Validator.ValidationException.class, () -> Validator.email("not-an-email"));
        assertThrows(Validator.ValidationException.class, () -> Validator.password("short1"));
        assertThrows(Validator.ValidationException.class, () -> Validator.password("onlyletters"));
        assertThrows(Validator.ValidationException.class, () -> Validator.date("2026-13-40"));
        assertThrows(Validator.ValidationException.class, () -> Validator.slot(10, 10));
        assertThrows(Validator.ValidationException.class, () -> Validator.text("a".repeat(301), 300, true, "Motif"));
        assertEquals("user1@univ.dz", Validator.email(" User1@Univ.dz "));
    }
}
