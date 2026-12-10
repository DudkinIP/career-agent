package org.example.careeragent.search;

import java.time.Duration;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.config.SearchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class TavilyWebSearchTest {
    private MockRestServiceServer server;
    private TavilyWebSearch web;

    @BeforeEach
    void setup() {
        var builder = RestClient.builder().baseUrl("https://api.tavily.com");
        server = MockRestServiceServer.bindTo(builder).build();
        web = new TavilyWebSearch(builder.build(), new SearchProperties("https://api.tavily.com", "test-key",
                3, 5, 8, 1000, 5, Duration.ofSeconds(30)));
    }

    @Test
    void searchUsesDocumentedContractAndExplicitDomainExclusion() {
        server.expect(requestTo("https://api.tavily.com/search")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.query").value("системный аналитик"))
                .andExpect(jsonPath("$.exclude_domains[0]").value("hh.ru"))
                .andRespond(withSuccess("""
                        {"results":[{"title":"Аналитик","url":"https://company.example/jobs/1"}]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(web.search("системный аналитик -site:hh.ru")).hasSize(1);
        server.verify();
    }

    @Test
    void extractReadsPageRatherThanSearchSnippet() {
        server.expect(requestTo("https://api.tavily.com/extract"))
                .andExpect(jsonPath("$.urls[0]").value("https://company.example/jobs/1"))
                .andRespond(withSuccess("""
                        {"results":[{"url":"https://company.example/jobs/1","raw_content":"Полное описание"}],"failed_results":[]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(web.read("https://company.example/jobs/1").text()).isEqualTo("Полное описание");
        server.verify();
    }

    @Test
    void http200WithFailedResultsIsNotSuccess() {
        server.expect(requestTo("https://api.tavily.com/extract")).andRespond(withSuccess("""
                {"results":[],"failed_results":[{"url":"https://company.example/jobs/1","error":"Blocked"}]}
                """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> web.read("https://company.example/jobs/1")).isInstanceOf(ApiException.class);
    }

    @Test
    void malformedResponseDoesNotBecomeAnEmptySearch() {
        server.expect(requestTo("https://api.tavily.com/search"))
                .andRespond(withSuccess("{\"error\":\"unexpected\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> web.search("аналитик")).isInstanceOf(ApiException.class);
    }

    @Test
    void providerErrorDoesNotLeakItsResponseBody() {
        server.expect(requestTo("https://api.tavily.com/search"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("secret-provider-detail"));
        assertThatThrownBy(() -> web.search("аналитик")).isInstanceOf(ApiException.class)
                .hasMessageNotContaining("secret-provider-detail").hasMessageNotContaining("test-key");
    }
}
