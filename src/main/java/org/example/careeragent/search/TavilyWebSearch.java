package org.example.careeragent.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.config.SearchProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import static org.example.careeragent.search.SearchModels.*;

@Component
public class TavilyWebSearch implements WebSearch {
    private final RestClient client;
    private final SearchProperties settings;

    @Autowired
    public TavilyWebSearch(RestClient.Builder builder, SearchProperties settings) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(settings.timeout());
        this.client = builder.baseUrl(settings.baseUrl()).requestFactory(factory).build();
        this.settings = settings;
    }

    TavilyWebSearch(RestClient client, SearchProperties settings) {
        this.client = client;
        this.settings = settings;
    }

    @Override
    public void requireAvailable() {
        if (settings.apiKey() == null || settings.apiKey().isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Настройте TAVILY_API_KEY для поиска и чтения страниц.");
        }
    }

    @Override
    public List<SearchHit> search(String query) {
        var request = new HashMap<String, Object>(Map.of("query", query, "search_depth", "basic",
                "max_results", settings.resultsPerQuery(), "include_answer", false,
                "include_raw_content", false, "topic", "general"));
        if (query.endsWith(" -site:hh.ru")) {
            request.put("query", query.substring(0, query.length() - " -site:hh.ru".length()));
            request.put("exclude_domains", List.of("hh.ru"));
        }
        var response = post("/search", request);
        if (!response.path("results").isArray()) throw invalidResponse();
        var hits = new ArrayList<SearchHit>();
        for (JsonNode result : response.get("results")) {
            if (!result.path("url").isTextual() || result.path("url").asText().isBlank()) throw invalidResponse();
            hits.add(new SearchHit(result.path("title").asText(""), result.get("url").asText()));
        }
        return hits.stream().limit(settings.resultsPerQuery()).toList();
    }

    @Override
    public Page read(String url) {
        String normalized = UrlNormalizer.normalize(url);
        var response = post("/extract", Map.of("urls", List.of(normalized), "format", "text",
                "extract_depth", "advanced", "include_images", false, "timeout", 30));
        if (!response.path("results").isArray()) throw invalidResponse();
        for (JsonNode result : response.get("results")) {
            if (normalized.equals(result.path("url").asText()) && result.path("raw_content").isTextual()) {
                String content = result.get("raw_content").asText().strip();
                if (!content.isEmpty()) {
                    // Reading goes through Tavily; this application never fetches arbitrary page URLs itself.
                    return new Page(normalized, content.substring(0, Math.min(content.length(), settings.maxPageChars())),
                            Instant.now(), content.length() > settings.maxPageChars(), VacancyAvailability.isInactive(content));
                }
            }
        }
        // An HTTP 200 with failed_results is still a page-read failure, not an empty vacancy.
        throw new ApiException(HttpStatus.BAD_GATEWAY, "Не удалось прочитать страницу через сервис извлечения.");
    }

    private JsonNode post(String path, Object body) {
        requireAvailable();
        for (int attempt = 0; ; attempt++) {
            try {
                JsonNode response = client.post().uri(path).headers(h -> h.setBearerAuth(settings.apiKey()))
                        .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
                if (response == null) throw invalidResponse();
                return response;
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                if (attempt == 0 && (status == 502 || status == 503 || status == 504)) continue;
                String detail = switch (status) {
                    case 401, 403 -> " Проверьте ключ и права доступа.";
                    case 429, 432, 433 -> " Проверьте лимиты аккаунта.";
                    default -> "";
                };
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Tavily вернул HTTP " + status + "." + detail);
            } catch (ResourceAccessException e) {
                if (attempt == 0 && !Thread.currentThread().isInterrupted()) continue;
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Не удалось соединиться с Tavily.");
            } catch (RestClientException e) {
                throw invalidResponse();
            }
        }
    }

    private ApiException invalidResponse() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "Сервис поиска/чтения вернул некорректный ответ.");
    }
}
