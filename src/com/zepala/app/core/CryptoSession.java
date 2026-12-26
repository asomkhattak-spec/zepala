package com.zepala.app.core;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Ephemeral end-to-end session security using ECDH (P-256) + SHA-256 key derivation
 * + AES-256-GCM AEAD encryption. Generates a 6-digit visual pairing code so users
 * can verify they connected to the exact intended phone offline.
 */
public final class CryptoSession {

    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private final KeyPair keyPair;
    private final SecureRandom random = new SecureRandom();
    private SecretKey sessionKey;
    private String pairingCode = "------";

    public CryptoSession() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), random);
        this.keyPair = kpg.generateKeyPair();
    }

    public byte[] getPublicKeyEncoded() {
        return keyPair.getPublic().getEncoded();
    }

    public void establishSharedSecret(byte[] peerPublicKeyEncoded) throws GeneralSecurityException {
        KeyFactory kf = KeyFactory.getInstance("EC");
        PublicKey peerPub = kf.generatePublic(new X509EncodedKeySpec(peerPublicKeyEncoded));
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(keyPair.getPrivate());
        ka.doPhase(peerPub, true);
        byte[] rawSecret = ka.generateSecret();

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] derivedKey = sha.digest(rawSecret);
        this.sessionKey = new SecretKeySpec(derivedKey, "AES");

        // Derive deterministic 6-digit visual confirmation code from both public keys
        byte[] own = getPublicKeyEncoded();
        byte[] a = compareBytes(own, peerPublicKeyEncoded) <= 0 ? own : peerPublicKeyEncoded;
        byte[] b = (a == own) ? peerPublicKeyEncoded : own;
        sha.reset();
        sha.update(derivedKey);
        sha.update(a);
        sha.update(b);
        byte[] codeDigest = sha.digest();
        int num = ((codeDigest[0] & 0x7F) << 24)
                | ((codeDigest[1] & 0xFF) << 16)
                | ((codeDigest[2] & 0xFF) << 8)
                | (codeDigest[3] & 0xFF);
        int sixDigits = num % 1_000_000;
        String raw = String.format(java.util.Locale.US, "%06d", sixDigits);
        this.pairingCode = raw.substring(0, 3) + "-" + raw.substring(3);
    }

    public String getPairingCode() {
        return pairingCode;
    }

    public boolean isEstablished() {
        return sessionKey != null;
    }

    public byte[] encrypt(byte[] plaintext) throws GeneralSecurityException {
        if (sessionKey == null) {
            throw new IllegalStateException("Session key not established");
        }
        byte[] iv = new byte[GCM_IV_BYTES];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, sessionKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(plaintext);
        ByteBuffer buf = ByteBuffer.allocate(GCM_IV_BYTES + ciphertext.length);
        buf.put(iv);
        buf.put(ciphertext);
        return buf.array();
    }

    public byte[] decrypt(byte[] packet) throws GeneralSecurityException {
        if (sessionKey == null) {
            throw new IllegalStateException("Session key not established");
        }
        if (packet.length <= GCM_IV_BYTES) {
            throw new GeneralSecurityException("Encrypted packet too short");
        }
        byte[] iv = Arrays.copyOfRange(packet, 0, GCM_IV_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(packet, GCM_IV_BYTES, packet.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, sessionKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(ciphertext);
    }

    public static String sha256Hex(byte[] data) throws GeneralSecurityException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] digest = sha.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static int compareBytes(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int cmp = Integer.compare(a[i] & 0xFF, b[i] & 0xFF);
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(a.length, b.length);
    }
}
