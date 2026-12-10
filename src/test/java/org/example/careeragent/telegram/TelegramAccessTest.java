package org.example.careeragent.telegram;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TelegramAccessTest {
    @Test
    void usesOnlyExplicitIdsWhenListIsConfigured() {
        assertThat(TelegramBot.allowedChats("22, 33, 22", 11)).containsExactlyInAnyOrder(22L, 33L);
    }

    @Test
    void fallsBackToOwnerOrDeniesEveryone() {
        assertThat(TelegramBot.allowedChats("", 11)).containsExactly(11L);
        assertThat(TelegramBot.allowedChats("", 0)).isEmpty();
        assertThatThrownBy(() -> TelegramBot.allowedChats("22,garbage", 11))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
