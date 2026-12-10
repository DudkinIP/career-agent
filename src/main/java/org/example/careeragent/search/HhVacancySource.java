package org.example.careeragent.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.config.SearchProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import static org.example.careeragent.search.SearchModels.*;

@Component
class HhVacancySource {
    private static final String VACANCY_URL = "https://hh.ru/vacancy/";
    private final RestClient client;
    private final SearchProperties settings;
    private final boolean enabled;

    @Autowired
    HhVacancySource(RestClient.Builder builder, SearchProperties settings,
                    @Value("${career.hh.access-token}") String token,
                    @Value("${career.hh.user-agent}") String userAgent) {
        this(builder, settings, token, userAgent, requestFactory(settings));
    }

    private static JdkClientHttpRequestFactory requestFactory(SearchProperties settings) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(settings.timeout());
        return factory;
    }

    HhVacancySource(RestClient.Builder builder, SearchProperties settings, String token, String userAgent,
                    ClientHttpRequestFactory factory) {
        if (factory != null) builder.requestFactory(factory);
        this.client = builder.baseUrl("https://api.hh.ru")
                .defaultHeader("HH-User-Agent", userAgent)
                .defaultHeaders(headers -> headers.setBearerAuth(token.strip())).build();
        this.enabled = !token.isBlank();
        this.settings = settings;
    }

    boolean enabled() {
        return enabled;
    }

    List<SearchHit> search(String query) {
        var items = retrieve(client.get().uri("/vacancies?text={text}&per_page={limit}",
                query, settings.resultsPerQuery())).path("items");
        if (!items.isArray()) throw invalidResponse();
        var hits = new ArrayList<SearchHit>();
        for (var item : items) {
            String id = item.path("id").asText("");
            if (!id.matches("[0-9]+")) throw invalidResponse();
            hits.add(new SearchHit(item.path("name").asText(""), VACANCY_URL + id));
        }
        return hits.stream().limit(settings.resultsPerQuery()).toList();
    }

    static String vacancyId(String normalizedUrl) {
        var uri = URI.create(normalizedUrl);
        String host = uri.getHost();
        String path = uri.getPath();
        if ((host.equals("hh.ru") || host.endsWith(".hh.ru")) && path.matches("/vacancy/[0-9]+/?")) {
            return path.split("/")[2];
        }
        return null;
    }

    static String vacancyUrl(String id) {
        return VACANCY_URL + id;
    }

    Page read(String id) {
        var vacancy = retrieve(client.get().uri("/vacancies/{id}", id));
        String description = plainText(vacancy.path("description").asText(""));
        if (description.isBlank()) throw invalidResponse();
        var content = new StringBuilder();
        append(content, "Должность", vacancy.path("name"));
        append(content, "Работодатель", vacancy.path("employer").path("name"));
        append(content, "Регион", vacancy.path("area").path("name"));
        append(content, "Опыт", vacancy.path("experience").path("name"));
        var salary = vacancy.path("salary_range");
        if (!salary.isObject()) salary = vacancy.path("salary");
        if (salary.path("from").isNumber() || salary.path("to").isNumber()) {
            content.append("Зарплата");
            if (salary.path("from").isNumber()) content.append(" от ").append(salary.path("from").asText());
            if (salary.path("to").isNumber()) content.append(" до ").append(salary.path("to").asText());
            content.append(' ').append(salary.path("currency").asText(""));
            if (salary.path("gross").isBoolean()) {
                content.append(salary.path("gross").asBoolean() ? " до вычета налогов" : " на руки");
            }
            content.append('\n');
        }
        for (var format : vacancy.path("work_format")) {
            append(content, "Формат работы", format.path("name"));
        }
        var contacts = vacancy.path("contacts");
        append(content, "Контактное лицо", contacts.path("name"));
        append(content, "Email для связи", contacts.path("email"));
        for (var phone : contacts.path("phones")) {
            append(content, "Телефон для связи", phone.path("formatted"));
        }
        if (vacancy.path("archived").isBoolean()) {
            content.append(vacancy.path("archived").asBoolean()
                    ? "Вакансия в архиве.\n" : "Вакансия опубликована.\n");
        }
        content.append('\n').append(description);
        return new Page(VACANCY_URL + id, content.substring(0, Math.min(content.length(), settings.maxPageChars())),
                Instant.now(), content.length() > settings.maxPageChars());
    }

    private static void append(StringBuilder content, String label, JsonNode value) {
        String text = value.asText("");
        if (!text.isBlank()) content.append(label).append(": ").append(text).append('\n');
    }

    static String plainText(String html) {
        var text = new StringBuilder();
        try {
            new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
                @Override
                public void handleText(char[] data, int position) {
                    text.append(data);
                }

                @Override
                public void handleEndTag(HTML.Tag tag, int position) {
                    if (tag.isBlock()) text.append('\n');
                }

                @Override
                public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
                    if (tag == HTML.Tag.BR) text.append('\n');
                }
            }, true);
        } catch (IOException e) {
            throw invalidResponse();
        }
        return text.toString().strip();
    }

    private JsonNode retrieve(RestClient.RequestHeadersSpec<?> request) {
        try {
            var response = request.retrieve().body(JsonNode.class);
            if (response == null) throw invalidResponse();
            return response;
        } catch (RestClientException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Запрос к API hh.ru не выполнен. Проверьте токен, лимиты и соединение.");
        }
    }

    private static ApiException invalidResponse() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "API hh.ru вернул неполные данные о вакансиях.");
    }
}
