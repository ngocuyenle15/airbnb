package com.userservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Component
@Slf4j
public class PayoutAccountCrypto {
    /** Former hard-coded default; it is public in git history and must never protect real data. */
    static final String PUBLIC_LEGACY_KEY = "local-sandbox-change-me";

    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public PayoutAccountCrypto(@Value("${host-payout.encryption-key}") String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("HOST_PAYOUT_ENCRYPTION_KEY must be set");
        }
        if (PUBLIC_LEGACY_KEY.equals(secret)) {
            // Kept readable so existing rows can still be decrypted during re-encryption,
            // but this key is public: rotate it before storing real bank accounts.
            log.error("HOST_PAYOUT_ENCRYPTION_KEY is the public legacy key; rotate it and re-encrypt payout accounts");
        }
        try {
            this.key = new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot initialize payout account encryption", exception);
        }
    }

    public String encrypt(String value) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot encrypt payout account", exception);
        }
    }

    public String decrypt(String value) {
        try {
            byte[] payload = Base64.getDecoder().decode(value);
            byte[] iv = java.util.Arrays.copyOfRange(payload, 0, 12);
            byte[] encrypted = java.util.Arrays.copyOfRange(payload, 12, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot decrypt payout account", exception);
        }
    }
}
