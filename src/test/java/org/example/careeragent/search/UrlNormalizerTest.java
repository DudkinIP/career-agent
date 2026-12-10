package org.example.careeragent.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class UrlNormalizerTest {
    @Test
    void trackingAndFragmentsDoNotCreateDuplicateVacancies() {
        assertThat(UrlNormalizer.normalize("https://CAREERS.example:443/job?id=123&utm_source=mail#apply"))
                .isEqualTo("https://careers.example/job?id=123");
    }

    @Test
    void jobIdentityAndEscapedPathArePreserved() {
        assertThat(UrlNormalizer.normalize("https://careers.example/a%20b?job=12&language=ru"))
                .isEqualTo("https://careers.example/a%20b?job=12&language=ru");
        assertThat(UrlNormalizer.id("https://careers.example/job?id=1"))
                .isNotEqualTo(UrlNormalizer.id("https://careers.example/job?id=2"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc/passwd", "http://127.0.0.1/x", "http://localhost/x",
            "http://10.0.0.1/x", "http://app.internal/x", "https://user:password@example.com/x",
            "javascript:alert(1)", "http://[::1]/x"})
    void unsupportedAddressesAreRejected(String url) {
        assertThatThrownBy(() -> UrlNormalizer.normalize(url)).isInstanceOf(IllegalArgumentException.class);
    }
}
