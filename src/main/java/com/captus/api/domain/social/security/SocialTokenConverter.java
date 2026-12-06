package com.captus.api.domain.social.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@Converter
public class SocialTokenConverter implements AttributeConverter<String, String> {
    private static final String PREFIX = "v1:";
    private static final byte[] AAD = "captus:social-token:v1".getBytes(StandardCharsets.UTF_8);
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    public SocialTokenConverter(@Value("${app.social.token-encryption-key:}") String configured) {
        if (configured == null || configured.isBlank()) {
            key = null;
        } else {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(configured);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Social token encryption key must be Base64");
            }
            if (decoded.length != 32) {
                throw new IllegalArgumentException("Social token encryption key must contain 32 bytes");
            }
            key = new SecretKeySpec(decoded, "AES");
        }
    }

    @Override
    public String convertToDatabaseColumn(String token) {
        if (token == null) return null;
        requireKey();
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, nonce);
            byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length)
                            .put(nonce).put(encrypted).array());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to encrypt social token");
        }
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        if (stored == null) return null;
        requireKey();
        try {
            if (!stored.startsWith(PREFIX)) throw new IllegalArgumentException();
            byte[] payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (payload.length < 28) throw new IllegalArgumentException();
            ByteBuffer buffer = ByteBuffer.wrap(payload);
            byte[] nonce = new byte[12];
            buffer.get(nonce);
            byte[] encrypted = new byte[buffer.remaining()];
            buffer.get(encrypted);
            return new String(cipher(Cipher.DECRYPT_MODE, nonce).doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw new IllegalStateException("Unable to decrypt social token");
        }
    }

    private Cipher cipher(int mode, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(AAD);
        return cipher;
    }

    public boolean isConfigured() { return key != null; }

    private void requireKey() {
        if (key == null) throw new IllegalStateException("Social token encryption is not configured");
    }
}
