package org.example.careeragent;

import org.example.careeragent.ai.CareerIntelligence;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.search.WebSearch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class ApplicationConfigurationTest {
    @Autowired CareerIntelligence intelligence;
    @Autowired WebSearch web;

    @Test
    void applicationStartsWithoutSecretsAndReportsMissingProvidersClearly() {
        assertThatThrownBy(intelligence::requireAvailable).isInstanceOf(ApiException.class).hasMessageContaining("AI_ENABLED");
        assertThatThrownBy(web::requireAvailable).isInstanceOf(ApiException.class).hasMessageContaining("TAVILY_API_KEY");
    }
}
