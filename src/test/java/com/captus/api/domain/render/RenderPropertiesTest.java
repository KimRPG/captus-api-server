package com.captus.api.domain.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.render.config.RenderProperties;
import org.junit.jupiter.api.Test;

class RenderPropertiesTest {

    @Test
    void acceptsDisabledDefaultsAndDoesNotPrintTheToken() {
        assertThat(new RenderProperties(null, null).internalToken()).isEmpty();
        String token = "a".repeat(64);
        assertThat(new RenderProperties(token, "http://localhost:3000").toString())
                .doesNotContain(token);
    }

    @Test
    void rejectsWeakTokensAndUntrustedOriginShapes() {
        assertThatThrownBy(() -> new RenderProperties("short", ""))
                .isInstanceOf(IllegalArgumentException.class);
        for (String origin :
                new String[] {
                    "file:///tmp/render",
                    "https://user:pass@example.com",
                    "https://example.com/path",
                    "https://example.com?q=secret",
                    "https://example.com/#fragment"
                }) {
            assertThatThrownBy(() -> new RenderProperties("a".repeat(64), origin))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new RenderProperties("", "https://example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
