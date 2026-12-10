package org.example.careeragent.telegram;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.example.careeragent.search.SearchModels.*;

class TelegramVacancyCardTest {
    @Test
    void escapesVacancyContentAndKeepsTheDraftOutsideTheCard() {
        var analysis = new VacancyAnalysis(true, true, "A < B", "R&D", Availability.UNKNOWN, "", 88,
                List.of(), List.of(), List.of(), List.of(), "<example>", "name@example.com", "", "Draft text");
        var vacancy = new Recommendation(UUID.randomUUID(), "https://company.example/jobs/1", analysis,
                Instant.now(), true, true);

        assertThat(TelegramVacancyCard.render(vacancy))
                .contains("<b>A &lt; B</b>", "R&amp;D", "&lt;example&gt;", "Приём откликов нужно проверить")
                .doesNotContain("Draft text", vacancy.url());
    }
}
