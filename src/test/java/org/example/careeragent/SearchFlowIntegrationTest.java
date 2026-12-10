package org.example.careeragent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.example.careeragent.ai.CareerIntelligence;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.profile.ProfileRepository;
import org.example.careeragent.profile.ProfileService;
import org.example.careeragent.search.SearchRepository;
import org.example.careeragent.search.SearchService;
import org.example.careeragent.search.WebSearch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.example.careeragent.profile.ProfileModels.*;
import static org.example.careeragent.search.SearchModels.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:career-search-flow;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SearchFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProfileRepository profiles;
    @Autowired ProfileService profileService;
    @Autowired SearchService searches;
    @Autowired SearchRepository results;
    @MockitoBean CareerIntelligence intelligence;
    @MockitoBean WebSearch web;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("DELETE FROM search_run");
        jdbc.update("DELETE FROM recommendation");
        jdbc.update("DELETE FROM vacancy");
        jdbc.update("DELETE FROM search_profile");
    }

    @Test
    void conversationConfirmationSearchAndRepeatedSearchWorkThroughHttp() throws Exception {
        var initial = json.readValue(mvc.perform(post("/api/profiles")).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray(), ProfileState.class);
        when(intelligence.discuss(any(), anyList())).thenReturn(new ProfileProposal(analyst(), "Проверьте профиль", List.of()));
        var conversation = json.readValue(mvc.perform(post("/api/profiles/{id}/messages", initial.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(new MessageRequest(0, "Ищу работу аналитиком, только удалённо"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), ConversationResult.class);
        assertThat(conversation.state().confirmed()).isFalse();
        mvc.perform(post("/api/profiles/{id}/searches", initial.id())).andExpect(status().isConflict());
        verify(web, never()).search(anyString());

        mvc.perform(post("/api/profiles/{id}/confirm", initial.id()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new RevisionRequest(conversation.state().revision()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmed").value(true));
        stubSuccessfulSearch();
        var first = json.readValue(mvc.perform(post("/api/profiles/{id}/searches", initial.id()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), SearchReport.class);
        assertThat(first.status()).isEqualTo(RunStatus.COMPLETE);
        assertThat(first.discovered()).isEqualTo(1);
        assertThat(first.recommendations()).hasSize(1);
        assertThat(first.recommendations().getFirst().isNew()).isTrue();
        assertThat(first.recommendations().getFirst().url()).isEqualTo(page().url());
        var analysis = first.recommendations().getFirst().analysis();
        assertThat(analysis.contact()).isEqualTo("Рекрутер Анна: jobs@company.example");
        assertThat(analysis.messageDraft()).isEqualTo("Здравствуйте, Анна!\n\nМеня заинтересовала вакансия системного аналитика. У меня есть опыт работы с SQL.");

        var second = searches.search(initial.id());
        assertThat(second.recommendations().getFirst().id()).isEqualTo(first.recommendations().getFirst().id());
        assertThat(second.recommendations().getFirst().isNew()).isFalse();
        assertThat(results.latestReport(profiles.get(initial.id())).id()).isEqualTo(second.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recommendation", Integer.class)).isEqualTo(1);
        mvc.perform(get("/api/profiles/{id}/searches/{run}", initial.id(), first.id()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETE"))
                .andExpect(jsonPath("$.recommendations[0].analysis.summary").value("Анализ данных с SQL, удалённо."));
        mvc.perform(get("/api/profiles/{id}/recommendations", initial.id()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].analysis.messageDraft").value(analysis.messageDraft()));
    }

    @Test
    void keepsReadingDistinctPagesUntilTenVacanciesPassReview() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        var hits = IntStream.rangeClosed(1, 14)
                .mapToObj(i -> new SearchHit("Системный аналитик", "https://company.example/jobs/" + i))
                .toList();
        when(web.search(anyString())).thenReturn(hits);
        when(web.read(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            String text = page().text();
            if (url.endsWith("/1")) text += " Вакансия в архиве.";
            return new Page(url, text, Instant.now());
        });

        var report = searches.search(profile.id());

        assertThat(report.discovered()).isEqualTo(14);
        assertThat(report.evaluated()).isEqualTo(11);
        assertThat(report.rejected()).isEqualTo(1);
        assertThat(report.recommendations()).hasSize(10);
        verify(web, times(11)).read(anyString());
        verify(intelligence, times(10)).analyze(any(), any());
        verify(web, never()).read("https://company.example/jobs/12");
    }

    @Test
    void searchProviderFailureIsRecordedWithoutDeletingExistingRecommendations() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        searches.search(profile.id());
        when(web.search(anyString())).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "Источник недоступен"));
        var failed = searches.search(profile.id());
        assertThat(failed.status()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.issues()).hasSize(2);
        assertThat(results.recommendations(profile)).hasSize(1);
        assertThat(results.getReport(profile.id(), failed.id()).status()).isEqualTo(RunStatus.FAILED);
    }

    @Test
    void unreadablePageIsNotAnalyzedFromItsSearchSnippet() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        when(web.read(anyString())).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "Страница недоступна"));
        var report = searches.search(profile.id());
        assertThat(report.status()).isEqualTo(RunStatus.PARTIAL);
        assertThat(report.recommendations()).isEmpty();
        assertThat(report.issues().getFirst().stage()).isEqualTo("READ");
        verify(intelligence, never()).analyze(any(), any());
    }

    @Test
    void editingProfileRequiresConfirmationAndHidesPreviousVersionRecommendations() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        searches.search(profile.id());
        var edited = profileService.edit(profile.id(), new UpdateRequest(profile.revision(), analyst()));
        assertThat(edited.confirmed()).isFalse();
        assertThat(results.recommendations(edited)).isEmpty();
        assertThatThrownBy(() -> searches.search(edited.id())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> profileService.confirm(profile.id(), new RevisionRequest(profile.revision())))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void profileChangeDuringSearchPreventsPublishingStaleResults() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        when(web.read(anyString())).thenAnswer(invocation -> {
            profileService.edit(profile.id(), new UpdateRequest(profile.revision(), analyst()));
            return page();
        });
        assertThatThrownBy(() -> searches.search(profile.id())).isInstanceOf(ApiException.class)
                .hasMessageContaining("изменился во время поиска");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recommendation", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM search_run", Integer.class)).isZero();
    }

    @Test
    void explicitMismatchExcludesVacancyDespiteHighScore() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        var office = new Page(page().url(), "Системный аналитик. SQL. Только офис. Приём откликов открыт.", Instant.now());
        when(web.read(anyString())).thenReturn(office);
        when(intelligence.analyze(any(), any())).thenReturn(new VacancyAnalysis(true, true,
                "Системный аналитик", "Компания", Availability.OPEN, "Приём откликов открыт.", 100,
                List.of(new Evidence("SQL", "SQL.")), List.of(), List.of(),
                List.of(new ConstraintCheck(0, Match.MISMATCH, "Только офис."))));
        var report = searches.search(profile.id());
        assertThat(report.recommendations()).isEmpty();
        assertThat(report.rejected()).isEqualTo(1);
        assertThat(report.status()).isEqualTo(RunStatus.COMPLETE);
    }

    @Test
    void missingModelChecksProducePartialResultInsteadOfRecommendation() {
        var profile = confirmedProfile();
        stubSuccessfulSearch();
        when(intelligence.analyze(any(), any())).thenReturn(new VacancyAnalysis(true, true,
                "Аналитик", "", Availability.UNKNOWN, "", 90,
                List.of(new Evidence("SQL", "SQL.")), List.of(), List.of(), List.of()));
        var report = searches.search(profile.id());
        assertThat(report.status()).isEqualTo(RunStatus.PARTIAL);
        assertThat(report.recommendations()).isEmpty();
        assertThat(report.issues().getFirst().stage()).isEqualTo("ANALYZE");
    }

    @Test
    void invalidRequestsReturnClientError() throws Exception {
        mvc.perform(get("/api/profiles/not-a-uuid")).andExpect(status().isBadRequest());
        var profile = profiles.create();
        mvc.perform(post("/api/profiles/{id}/messages", profile.id())
                .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":0,\"text\":\"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/profiles/{id}/confirm", profile.id())
                .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/profiles/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    private ProfileState confirmedProfile() {
        var profile = profiles.create();
        var edited = profileService.edit(profile.id(), new UpdateRequest(profile.revision(), analyst()));
        return profileService.confirm(edited.id(), new RevisionRequest(edited.revision()));
    }

    private ProfileData analyst() {
        return new ProfileData("Системный аналитик", "Анализ требований", List.of("SQL"),
                List.of("Только удалённая работа"), List.of());
    }

    private Page page() {
        return new Page("https://company.example/jobs/1",
                "Системный аналитик. SQL. Удалённо. Приём откликов открыт. Рекрутер Анна: jobs@company.example",
                Instant.now());
    }

    private void stubSuccessfulSearch() {
        when(intelligence.plan(any())).thenReturn(new SearchPlan(List.of("аналитик вакансии", "аналитик карьера")));
        when(web.search(anyString())).thenReturn(List.of(new SearchHit("Аналитик", page().url()),
                new SearchHit("Аналитик", page().url() + "?utm_source=test#apply")));
        when(web.read(anyString())).thenReturn(page());
        when(intelligence.analyze(any(), any())).thenReturn(new VacancyAnalysis(true, true,
                "Системный аналитик", "Компания", Availability.OPEN, "Приём откликов открыт.", 85,
                List.of(new Evidence("Есть SQL", "SQL.")), List.of(), List.of(),
                List.of(new ConstraintCheck(0, Match.MATCH, "Удалённо.")),
                "Анализ данных с SQL, удалённо.", "Рекрутер Анна: jobs@company.example", "Анна",
                "Меня заинтересовала вакансия системного аналитика. У меня есть опыт работы с SQL."));
    }
}
