package com.featureiq.backend;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authenticated AES-256-GCM credential protection and trusted-source validation for FeatureIQ's
 * local Wi-Fi provisioning channel. Ensures Wi-Fi passwords never cross unauthenticated RMI.
 */
public final class ManagementCrypto {

    public static final int DEFAULT_MGMT_PORT = 18443;
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final byte[] AAD = "FIQ1-WIFI-MGMT-V1".getBytes(StandardCharsets.UTF_8);
    private static final long REPLAY_WINDOW_MS = 90_000L;
    private static final SecureRandom RNG = new SecureRandom();

    private final SecretKey key;
    private final Map<String, Long> seenNonces = new ConcurrentHashMap<>();

    public ManagementCrypto(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length != 32) {
            throw new IllegalArgumentException("Management key must be exactly 32 bytes (256-bit)");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    public static Path resolveKeyFile() {
        String env = System.getenv("FEATUREIQ_MGMT_KEY_FILE");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        return Path.of(System.getProperty("user.home"), ".config", "featureiq", "mgmt.key");
    }

    public static synchronized byte[] loadOrCreateKeyBytes(Path keyFile) throws IOException {
        if (Files.exists(keyFile)) {
            byte[] existing = Files.readAllBytes(keyFile);
            if (existing.length == 32) {
                return existing;
            }
        }
        if (keyFile.getParent() != null) {
            Files.createDirectories(keyFile.getParent());
        }
        byte[] fresh = new byte[32];
        RNG.nextBytes(fresh);
        Files.write(keyFile, fresh);
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
            );
            Files.setPosixFilePermissions(keyFile, perms);
        } catch (UnsupportedOperationException ignored) {
        }
        return fresh;
    }

    public static boolean isTrustedSourceAddress(InetAddress addr, boolean allowInternalDockerNet) {
        if (addr == null) {
            return false;
        }
        if (addr.isLoopbackAddress()) {
            return true;
        }
        return allowInternalDockerNet && addr.isSiteLocalAddress();
    }

    public String encrypt(String plaintextUtf8) throws Exception {
        byte[] pt = plaintextUtf8.getBytes(StandardCharsets.UTF_8);
        try {
            return encryptBytes(pt);
        } finally {
            java.util.Arrays.fill(pt, (byte) 0);
        }
    }

    public String encryptBytes(byte[] pt) throws Exception {
        byte[] iv = new byte[GCM_IV_LEN];
        RNG.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(AAD);
        byte[] ct = cipher.doFinal(pt);

        ByteBuffer combined = ByteBuffer.allocate(iv.length + ct.length);
        combined.put(iv);
        combined.put(ct);
        return Base64.getEncoder().encodeToString(combined.array());
    }

    public String decrypt(String b64Envelope) throws Exception {
        byte[] raw = Base64.getDecoder().decode(b64Envelope.trim());
        if (raw.length <= GCM_IV_LEN + 16) {
            throw new IllegalArgumentException("Invalid encrypted envelope");
        }
        byte[] iv = new byte[GCM_IV_LEN];
        byte[] ct = new byte[raw.length - GCM_IV_LEN];
        System.arraycopy(raw, 0, iv, 0, GCM_IV_LEN);
        System.arraycopy(raw, GCM_IV_LEN, ct, 0, ct.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(AAD);
        byte[] pt = cipher.doFinal(ct);
        return new String(pt, StandardCharsets.UTF_8);
    }

    public boolean acceptTimestampAndNonce(long timestampMs, String nonce) {
        long now = System.currentTimeMillis();
        if (nonce == null || nonce.isBlank() || Math.abs(now - timestampMs) > REPLAY_WINDOW_MS) {
            return false;
        }
        long cutoff = now - REPLAY_WINDOW_MS;
        seenNonces.entrySet().removeIf(e -> e.getValue() < cutoff);
        return seenNonces.putIfAbsent(nonce, timestampMs) == null;
    }
}
