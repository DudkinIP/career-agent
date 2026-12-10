package org.example.careeragent.search;

import java.time.Instant;
import java.util.List;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.profile.ProfileModels.ProfileData;
import org.example.careeragent.profile.ProfileModels.SearchRegion;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.example.careeragent.search.SearchModels.*;

class RecommendationPolicyTest {
    private final RecommendationPolicy policy = new RecommendationPolicy();
    private final ProfileData profile = new ProfileData("Системный аналитик", "Опыт анализа", List.of("SQL"),
            List.of("Только удалённая работа"), List.of());
    private final Page page = new Page("https://company.example/jobs/1",
            "Системный аналитик. Требуется SQL. Только офис. Отклики открыты.", Instant.now());

    @Test
    void explicitHardMismatchOverridesPerfectScore() {
        var result = policy.review(profile, page, analysis(Match.MISMATCH, "Только офис.", "Требуется SQL."));
        assertThat(result.accepted()).isFalse();
    }

    @Test
    void unknownRequirementIsVisibleAndNotInventedAsAMatch() {
        var result = policy.review(profile, page, analysis(Match.UNKNOWN, "", "Требуется SQL."));
        assertThat(result.accepted()).isTrue();
        assertThat(result.needsReview()).isTrue();
        assertThat(result.analysis().unknowns()).anyMatch(s -> s.contains("Только удалённая работа"));
    }

    @Test
    void relevantVacancyWithUnconfirmedAvailabilityRequiresReview() {
        var source = analysis(Match.UNKNOWN, "", "Требуется SQL.");
        var vacancy = new VacancyAnalysis(true, true, source.title(), source.employer(), Availability.UNKNOWN,
                "", source.score(), source.reasons(), source.gaps(), List.of(), source.constraints());
        var result = policy.review(profile, page, vacancy);
        assertThat(result.accepted()).isTrue();
        assertThat(result.needsReview()).isTrue();
        assertThat(result.analysis().availability()).isEqualTo(Availability.UNKNOWN);
    }

    @Test
    void juniorAndMiddleGoalExcludesSeniorVacanciesButAllowsMiddle() {
        var target = new ProfileData("Системный аналитик Junior+/Middle", "", List.of(), List.of(), List.of());
        for (String title : List.of("Senior System Analyst", "Системный аналитик (Middle+/Senior)",
                "Ведущий системный аналитик")) {
            assertThat(policy.review(target, page, vacancyWithTitle(title)).accepted()).isFalse();
        }
        assertThat(policy.review(target, page, vacancyWithTitle("Middle System Analyst")).accepted()).isTrue();
        var seniorTarget = new ProfileData("Senior System Analyst", "", List.of(), List.of(), List.of());
        assertThat(policy.review(seniorTarget, page, vacancyWithTitle("Senior System Analyst")).accepted()).isTrue();
    }

    private VacancyAnalysis vacancyWithTitle(String title) {
        return new VacancyAnalysis(true, true, title, "", Availability.OPEN, "Отклики открыты.", 90,
                List.of(new Evidence("SQL", "Требуется SQL.")), List.of(), List.of(), List.of());
    }

    @Test
    void explicitRegionRequiresEvidenceFromTheVacancyPage() {
        var source = vacancyWithTitle("Аналитик");
        var target = new ProfileData("Аналитик", "", List.of(), List.of(), List.of(), SearchRegion.ABROAD);
        var abroad = new Page(page.url(), page.text() + " Место работы: Сербия.", page.fetchedAt());
        var assessment = new VacancyAnalysis(true, true, source.title(), "", Availability.OPEN,
                source.availabilityQuote(), source.score(), source.reasons(), List.of(), List.of(), List.of(),
                null, null, null, null, new RegionCheck(Match.MATCH, "Место работы: Сербия."));
        assertThat(policy.review(target, abroad, assessment).accepted()).isTrue();
        assertThat(policy.review(target, page, assessment).accepted()).isFalse();
        assertThat(policy.review(target.withSearchRegion(SearchRegion.ANY), page, source).accepted()).isTrue();
    }

    @Test
    void inventedConstraintEvidenceBecomesUnknown() {
        var result = policy.review(profile, page, analysis(Match.MATCH, "Можно работать удалённо.", "Требуется SQL."));
        assertThat(result.analysis().constraints().getFirst().result()).isEqualTo(Match.UNKNOWN);
        assertThat(result.needsReview()).isTrue();
    }

    @Test
    void fabricatedRecommendationEvidenceIsRejected() {
        assertThatThrownBy(() -> policy.review(profile, page, analysis(Match.UNKNOWN, "", "Зарплата 500000 рублей")))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void modelMustCheckEveryHardRequirement() {
        var source = analysis(Match.UNKNOWN, "", "Требуется SQL.");
        var incomplete = new VacancyAnalysis(true, true, source.title(), source.employer(), source.availability(),
                source.availabilityQuote(), 100, source.reasons(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> policy.review(profile, page, incomplete)).isInstanceOf(ApiException.class);
    }

    @Test
    void closedVacanciesAreRejected() {
        var closed = new Page(page.url(), page.text() + " Вакансия закрыта.", Instant.now());
        var source = analysis(Match.UNKNOWN, "", "Требуется SQL.");
        var analysis = new VacancyAnalysis(true, true, source.title(), source.employer(), Availability.CLOSED,
                "Вакансия закрыта.", 100, source.reasons(), List.of(), List.of(), source.constraints());
        assertThat(policy.review(profile, closed, analysis).accepted()).isFalse();
    }

    @Test
    void truncatedPagesAreExplicitlyMarkedForReview() {
        var result = policy.review(new ProfileData("Аналитик", "", List.of(), List.of(), List.of()),
                new Page(page.url(), page.text(), page.fetchedAt(), true),
                new VacancyAnalysis(true, true, "Аналитик", "", Availability.OPEN, "Отклики открыты.", 80,
                        List.of(new Evidence("SQL", "Требуется SQL.")), List.of(), List.of(), List.of()));
        assertThat(result.needsReview()).isTrue();
        assertThat(result.analysis().unknowns()).anyMatch(s -> s.contains("начальная часть"));
    }

    private VacancyAnalysis analysis(Match match, String quote, String reasonQuote) {
        return new VacancyAnalysis(true, true, "Системный аналитик", "Компания", Availability.OPEN,
                "Отклики открыты.", 100, List.of(new Evidence("Есть задачи с SQL", reasonQuote)),
                List.of(), List.of(), List.of(new ConstraintCheck(0, match, quote)));
    }
}
