package org.example.careeragent.search;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import static org.example.careeragent.search.SearchModels.Page;

@Component
class VacancyPageReader {
    private final RestClient client;

    VacancyPageReader() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(4)).build());
        factory.setReadTimeout(Duration.ofSeconds(6));
        client = RestClient.builder().requestFactory(factory).build();
    }

    Page read(String url, int maxChars) {
        URI original = URI.create(url);
        String host = original.getHost();
        String path = original.getRawPath();
        if (!("hh.ru".equals(host) && path.matches("/vacancy/[0-9]+/?")
                || "career.habr.com".equals(host) && path.matches("/vacancies/[0-9]+/?"))) return null;
        try {
            return client.get().uri(URI.create("https://" + host + path)).exchange((request, response) -> {
                Instant now = Instant.now();
                int status = response.getStatusCode().value();
                if (status == 404 || status == 410) {
                    return new Page(url, "Карточка вакансии больше недоступна.", now, false, true);
                }
                if (!response.getStatusCode().is2xxSuccessful()) return null;
                String html = new String(response.getBody().readNBytes(1_000_000), StandardCharsets.UTF_8);
                String text = HhVacancySource.plainText(html);
                if (VacancyAvailability.isInactive(text) || VacancyAvailability.isExpiredPosting(html, now)) {
                    return new Page(url, "Карточка вакансии закрыта или в архиве.", now, false, true);
                }
                if (!VacancyAvailability.hasPostingSchema(html) || text.isBlank()) return null;
                return new Page(url, text.substring(0, Math.min(text.length(), maxChars)), now,
                        text.length() > maxChars, false);
            });
        } catch (RestClientException e) {
            return null;
        }
    }
}
