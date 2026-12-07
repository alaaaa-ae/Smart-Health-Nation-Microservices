package com.g1.msidentiteins.dgsn;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Simulated CNIE: an EC P-256 key pair. The private key is stored only inside a card file, encrypted
 * with the PIN (AES-GCM, key derived by PBKDF2-HMAC-SHA256 over the UTF-8 PIN). The server keeps the
 * public key and checks a signature; it never sees the PIN or the private key.
 * <p>
 * PBKDF2 is implemented here, over UTF-8 bytes, so the browser ({@code TextEncoder} + WebCrypto) and
 * the JVM produce the same key. {@code PBEKeySpec} would hash UTF-16BE and the card would not open.
 */
public final class VirtualCard {

    public static final int ITERATIONS = 100_000;
    public static final String KDF = "PBKDF2-HMAC-SHA256";
    private static final int VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int AES_KEY_BYTES = 32;
    private static final String SIGNATURE = "SHA256withECDSAinP1363Format";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();

    private VirtualCard() {
    }

    /** Stable opaque subject for a demo citizen. Not the CNIE. */
    public static String subjectId(String cnie) {
        return "dgsn:" + UUID.nameUUIDFromBytes(("smart-health-dgsn:" + cnie).getBytes(StandardCharsets.UTF_8));
    }

    /** Fresh card file. The private key exists only inside {@code ciphertext}. */
    public static File issue(String cnie, String pin) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        byte[] salt = random(16);
        byte[] iv = random(12);
        byte[] ciphertext = encrypt(pair.getPrivate().getEncoded(), pin, salt, iv);
        return new File(VERSION, cnie, subjectId(cnie),
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                KDF, ITERATIONS,
                Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(iv),
                Base64.getEncoder().encodeToString(ciphertext));
    }

    /** PKCS#8 private key, or empty when the PIN does not open the card. */
    public static Optional<byte[]> open(File card, String pin) {
        if (card == null || card.version() != VERSION || !KDF.equals(card.kdf()) || pin == null || pin.isEmpty()) {
            return Optional.empty();
        }
        try {
            byte[] key = pbkdf2(pin.getBytes(StandardCharsets.UTF_8), Base64.getDecoder().decode(card.salt()),
                    card.iterations(), AES_KEY_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, Base64.getDecoder().decode(card.iv())));
            return Optional.of(cipher.doFinal(Base64.getDecoder().decode(card.ciphertext())));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** IEEE P1363 signature (the encoding WebCrypto produces), over {@code message}. */
    public static byte[] sign(byte[] pkcs8PrivateKey, byte[] message) throws GeneralSecurityException {
        PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8PrivateKey));
        Signature signature = Signature.getInstance(SIGNATURE);
        signature.initSign(key);
        signature.update(message);
        return signature.sign();
    }

    public static boolean verify(String publicKeySpki, byte[] message, byte[] signature) {
        if (publicKeySpki == null || message == null || signature == null || signature.length == 0) {
            return false;
        }
        try {
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeySpki)));
            Signature verifier = Signature.getInstance(SIGNATURE);
            verifier.initVerify(key);
            verifier.update(message);
            return verifier.verify(signature);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    public static String payload(String challengeId, String nonce, String cnie) {
        return "v1." + challengeId + "." + nonce + "." + cnie;
    }

    public static String toJson(File card) {
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(card);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static File parse(String json) {
        try {
            return JSON.readValue(json, File.class);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Carte virtuelle illisible", e);
        }
    }

    /** UTF-8 PBKDF2-HMAC-SHA256. Visible for the known-answer test. */
    static byte[] pbkdf2(byte[] password, byte[] salt, int iterations, int length) throws GeneralSecurityException {
        if (iterations < 1 || length < 1) {
            throw new GeneralSecurityException("PBKDF2 parameters");
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));
        int hashLength = mac.getMacLength();
        byte[] derived = new byte[length];
        byte[] block = Arrays.copyOf(salt, salt.length + 4);
        int offset = 0;
        for (int counter = 1; offset < length; counter++) {
            block[salt.length] = (byte) (counter >>> 24);
            block[salt.length + 1] = (byte) (counter >>> 16);
            block[salt.length + 2] = (byte) (counter >>> 8);
            block[salt.length + 3] = (byte) counter;
            byte[] mixed = mac.doFinal(block);
            byte[] chunk = mixed.clone();
            for (int i = 1; i < iterations; i++) {
                mixed = mac.doFinal(mixed);
                for (int b = 0; b < hashLength; b++) {
                    chunk[b] ^= mixed[b];
                }
            }
            int take = Math.min(hashLength, length - offset);
            System.arraycopy(chunk, 0, derived, offset, take);
            offset += take;
        }
        return derived;
    }

    private static byte[] encrypt(byte[] pkcs8, String pin, byte[] salt, byte[] iv) throws GeneralSecurityException {
        byte[] key = pbkdf2(pin.getBytes(StandardCharsets.UTF_8), salt, ITERATIONS, AES_KEY_BYTES);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(pkcs8);
    }

    private static byte[] random(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    public record File(
            @JsonProperty("v") int version,
            String cnie,
            @JsonProperty("sub_dgsn") String subDgsn,
            @JsonProperty("public_key_spki") String publicKeySpki,
            String kdf,
            int iterations,
            String salt,
            String iv,
            String ciphertext) {
    }
}
