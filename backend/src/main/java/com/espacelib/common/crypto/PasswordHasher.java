package com.espacelib.common.crypto;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

/**
 * Argon2id password hashing (winner of the Password Hashing Competition,
 * recommended by OWASP). Argon2id is deliberately slow and memory-hard, so
 * an attacker who steals the hash cannot test billions of guesses per second
 * on GPUs.
 *
 * Hashes are stored in the PHC string format:
 *   $argon2id$v=19$m=65536,t=3,p=1$<salt b64>$<hash b64>
 *
 * The same function also derives the key-encryption key (KEK) that protects
 * the peer's private keys (see {@link KeyStoreManager}), using a different salt.
 */
public final class PasswordHasher {

    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;

    private final int memoryKiB;
    private final int iterations;
    private final int parallelism;

    public PasswordHasher(int memoryKiB, int iterations, int parallelism) {
        this.memoryKiB = memoryKiB;
        this.iterations = iterations;
        this.parallelism = parallelism;
    }

    public String hash(char[] password) {
        byte[] salt = Aead.randomBytes(SALT_BYTES);
        byte[] h = derive(password, salt, memoryKiB, iterations, parallelism, HASH_BYTES);
        Base64.Encoder enc = Base64.getEncoder().withoutPadding();
        return "$argon2id$v=19$m=" + memoryKiB + ",t=" + iterations + ",p=" + parallelism
            + "$" + enc.encodeToString(salt) + "$" + enc.encodeToString(h);
    }

    /** Constant-time verification against a stored PHC string. */
    public static boolean verify(char[] password, String phc) {
        try {
            String[] parts = phc.split("\\$");
            // ["", "argon2id", "v=19", "m=..,t=..,p=..", salt, hash]
            if (parts.length != 6 || !parts[1].equals("argon2id")) return false;
            int m = 0, t = 0, p = 0;
            for (String kv : parts[3].split(",")) {
                String[] x = kv.split("=");
                switch (x[0]) {
                    case "m": m = Integer.parseInt(x[1]); break;
                    case "t": t = Integer.parseInt(x[1]); break;
                    case "p": p = Integer.parseInt(x[1]); break;
                    default: return false;
                }
            }
            Base64.Decoder dec = Base64.getDecoder();
            byte[] salt = dec.decode(parts[4]);
            byte[] expected = dec.decode(parts[5]);
            byte[] actual = derive(password, salt, m, t, p, expected.length);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static byte[] derive(char[] password, byte[] salt, int memoryKiB, int iterations,
                                int parallelism, int outLen) {
        Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(memoryKiB)
            .withIterations(iterations)
            .withParallelism(parallelism)
            .build();
        Argon2BytesGenerator gen = new Argon2BytesGenerator();
        gen.init(params);
        byte[] pw = toUtf8(password);
        try {
            byte[] out = new byte[outLen];
            gen.generateBytes(pw, out);
            return out;
        } finally {
            Arrays.fill(pw, (byte) 0);
        }
    }

    public int memoryKiB() { return memoryKiB; }
    public int iterations() { return iterations; }
    public int parallelism() { return parallelism; }

    private static byte[] toUtf8(char[] chars) {
        ByteBuffer bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars));
        byte[] out = Arrays.copyOfRange(bb.array(), bb.position(), bb.limit());
        Arrays.fill(bb.array(), (byte) 0);
        return out;
    }
}
