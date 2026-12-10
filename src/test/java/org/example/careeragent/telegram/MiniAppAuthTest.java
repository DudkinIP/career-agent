package org.example.careeragent.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.example.careeragent.api.ApiException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MiniAppAuthTest {
    private static final String DATA = "auth_date=1700000000&user=%7B%22id%22%3A42%7D"
            + "&hash=55c82340250ec4edf2a6026161aa0b129e7134ef1816894fa0b07c1d1916b23c";
    private static final Instant NOW = Instant.ofEpochSecond(1700000100);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void acceptsSignedUserAndRejectsTamperedOrExpiredData() {
        assertThat(MiniAppAuth.authenticate(DATA, "123:example", NOW, json)).isEqualTo(42);
        assertThatThrownBy(() -> MiniAppAuth.authenticate(DATA.replace("%3A42", "%3A43"), "123:example", NOW, json))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> MiniAppAuth.authenticate(DATA, "123:example", NOW.plusSeconds(50000), json))
                .isInstanceOf(ApiException.class);
    }
}
