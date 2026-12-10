package org.example.careeragent.search;

import java.time.Duration;
import org.example.careeragent.config.SearchProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HhVacancySourceTest {
    @Test
    void searchesAndReadsFullVacanciesThroughHhApi() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var settings = new SearchProperties("", "", 3, 5, 8, 1000, 5, Duration.ofSeconds(30));
        var hh = new HhVacancySource(builder, settings, "test-token", "CareerAgent/0.1 (test@example.com)", null);
        server.expect(requestTo("https://api.hh.ru/vacancies?text=Java%20%26%20SQL&per_page=5"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(header("HH-User-Agent", "CareerAgent/0.1 (test@example.com)"))
                .andRespond(withSuccess("""
                        {"items":[{"id":"42","name":"Analyst"}]}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.hh.ru/vacancies/42"))
                .andRespond(withSuccess("""
                        {"name":"Analyst","description":"<p>SQL &amp; Java</p><p>Remote</p>","archived":false}
                        """, MediaType.APPLICATION_JSON));

        assertThat(hh.search("Java & SQL")).extracting(SearchModels.SearchHit::url)
                .containsExactly("https://hh.ru/vacancy/42");
        assertThat(HhVacancySource.vacancyId("https://spb.hh.ru/vacancy/42?from=search")).isEqualTo("42");
        assertThat(HhVacancySource.vacancyId("https://fake-hh.ru/vacancy/42")).isNull();
        assertThat(hh.read("42").text()).contains("Analyst", "SQL & Java\nRemote");
        server.verify();
    }
}
