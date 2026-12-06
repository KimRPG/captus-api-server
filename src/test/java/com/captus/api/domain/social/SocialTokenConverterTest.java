package com.captus.api.domain.social;

import static org.assertj.core.api.Assertions.*;
import com.captus.api.domain.social.security.SocialTokenConverter;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SocialTokenConverterTest {
    private SocialTokenConverter converter(byte value) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, value);
        return new SocialTokenConverter(Base64.getEncoder().encodeToString(key));
    }

    @Test
    void encryptsWithRandomNonceAndRejectsTamperingAndWrongKey() {
        SocialTokenConverter converter = converter((byte) 1);
        String encrypted = converter.convertToDatabaseColumn("secret-token");
        assertThat(encrypted).startsWith("v1:").doesNotContain("secret-token");
        assertThat(converter.convertToDatabaseColumn("secret-token")).isNotEqualTo(encrypted);
        assertThat(converter.convertToEntityAttribute(encrypted)).isEqualTo("secret-token");
        byte[] bytes = Base64.getDecoder().decode(encrypted.substring(3));
        bytes[bytes.length - 1] ^= 1;
        assertThatThrownBy(() -> converter.convertToEntityAttribute("v1:" + Base64.getEncoder().encodeToString(bytes)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> converter((byte) 2).convertToEntityAttribute(encrypted))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failsClosedWithoutKeyAndRejectsPlaintext() {
        SocialTokenConverter missing = new SocialTokenConverter("");
        assertThat(missing.convertToDatabaseColumn(null)).isNull();
        assertThatThrownBy(() -> missing.convertToDatabaseColumn("token"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> converter((byte) 1).convertToEntityAttribute("plaintext"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SocialTokenConverter("bad"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
