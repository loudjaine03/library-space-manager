package com.espacelib.common.crypto;

import java.security.KeyPair;
import java.security.PrivateKey;
import javax.crypto.SecretKey;

/**
 * The server's secret keys, unlocked in memory at start-up with the master
 * password. They never leave the server process and are never stored in MongoDB.
 *
 * - keyPair : X25519 key pair; clients use the public key to encrypt passwords.
 * - dataKey : AES-256 key that encrypts personal data in MongoDB.
 */
public final class ServerKeys {

    private final KeyPair keyPair;
    private final SecretKey dataKey;
    public final String publicKeyB64;
    /** Short fingerprint of the public key, shown in logs. */
    public final String keyId;

    public ServerKeys(KeyPair keyPair, SecretKey dataKey) {
        this.keyPair = keyPair;
        this.dataKey = dataKey;
        this.publicKeyB64 = E2eCrypto.encodePublicKey(keyPair.getPublic());
        this.keyId = E2eCrypto.fingerprint(E2eCrypto.peerIdFor(publicKeyB64));
    }

    public PrivateKey privateKey() { return keyPair.getPrivate(); }

    public SecretKey dataKey() { return dataKey; }
}
