package org.example.careeragent.search;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.example.careeragent.ai.CareerIntelligence;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.config.SearchProperties;
import org.example.careeragent.profile.ProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import static org.example.careeragent.search.SearchModels.*;

@Service
public class SearchService {
    private static final Logger LOG = LoggerFactory.getLogger(SearchService.class);
    private static final Duration MAX_RUN_TIME = Duration.ofMinutes(12);
    private static final Pattern VACANCY_PATH = Pattern.compile("/(?:vacancy|vacancies|jobs?)/[^/]+");
    private final ProfileRepository profiles;
    private final SearchRepository searches;
    private final CareerIntelligence intelligence;
    private final WebSearch web;
    private final HhVacancySource hh;
    private final VacancyPageReader pageReader;
    private final RecommendationPolicy policy;
    private final SearchProperties settings;
    // This personal-use increment runs one bounded search at a time in one JVM.
    private final AtomicBoolean running = new AtomicBoolean();

    public SearchService(ProfileRepository profiles, SearchRepository searches, CareerIntelligence intelligence,
                         WebSearch web, HhVacancySource hh, VacancyPageReader pageReader,
                         RecommendationPolicy policy, SearchProperties settings) {
        this.profiles = profiles;
        this.searches = searches;
        this.intelligence = intelligence;
        this.web = web;
        this.hh = hh;
        this.pageReader = pageReader;
        this.policy = policy;
        this.settings = settings;
    }

    public SearchReport search(UUID profileId) {
        var profile = profiles.get(profileId);
        if (!profile.confirmed()) {
            throw new ApiException(HttpStatus.CONFLICT, "Сначала проверьте и подтвердите профиль поиска.");
        }
        intelligence.requireAvailable();
        web.requireAvailable();
        if (!running.compareAndSet(false, true)) {
            throw new ApiException(HttpStatus.CONFLICT, "Поиск уже выполняется. Дождитесь его завершения.");
        }
        try {
            var started = Instant.now();
            var deadline = started.plus(MAX_RUN_TIME);
            var runId = UUID.randomUUID();
            LOG.info("Поиск {} начат", runId);
            var issues = new ArrayList<SearchIssue>();
            List<String> queries;
            String hhQuery;
            try {
                queries = intelligence.plan(profile.profile()).queries().stream().map(String::strip)
                        .filter(q -> !q.isBlank()).distinct().limit(settings.maxQueries()).toList();
                if (queries.isEmpty()) throw new ApiException(HttpStatus.BAD_GATEWAY, "Модель не предложила поисковых запросов.");
                hhQuery = queries.getFirst();
                queries = new ArrayList<>(queries);
                // At least one query explicitly explores opportunities outside the user's current board.
                int last = queries.size() - 1;
                queries.set(last, queries.get(last) + " -site:hh.ru");
            } catch (ApiException e) {
                issues.add(new SearchIssue("PLAN", "", e.getMessage()));
                LOG.warn("Поиск {}: ошибка планирования. {}", runId, e.getMessage());
                return searches.save(profile, new SearchOutcome(runId, RunStatus.FAILED, List.of(), 0, 0, 0,
                        List.of(), List.of(), issues, started));
            }

            var batches = new ArrayList<List<SearchHit>>();
            int successfulQueries = 0;
            if (hh.enabled()) {
                try {
                    batches.add(hh.search(hhQuery));
                    successfulQueries++;
                } catch (ApiException e) {
                    issues.add(new SearchIssue("SEARCH", "hh.ru: " + hhQuery, e.getMessage()));
                }
            }
            for (String query : queries) {
                try {
                    batches.add(web.search(query));
                    successfulQueries++;
                } catch (ApiException e) {
                    issues.add(new SearchIssue("SEARCH", query, e.getMessage()));
                }
            }
            // Interleave queries so the first query cannot consume the entire page budget.
            var urls = new LinkedHashMap<String, String>();
            int longest = batches.stream().mapToInt(List::size).max().orElse(0);
            for (int i = 0; i < longest; i++) {
                for (var batch : batches) {
                    if (i >= batch.size()) continue;
                    try {
                        String url = UrlNormalizer.normalize(batch.get(i).url());
                        var uri = URI.create(url);
                        if ("/".equals(uri.getPath()) || ("career.habr.com".equals(uri.getHost())
                                && !uri.getPath().matches("/vacancies/[0-9]+/?"))) continue;
                        String hhId = HhVacancySource.vacancyId(url);
                        String key = hhId == null ? url : HhVacancySource.vacancyUrl(hhId);
                        urls.putIfAbsent(key, hh.enabled() ? key : url);
                    } catch (IllegalArgumentException e) {
                        issues.add(new SearchIssue("URL", "", "Источник вернул неподдерживаемый адрес страницы."));
                    }
                }
            }
            var candidates = new ArrayList<Candidate>();
            var rejectedUrls = new ArrayList<String>();
            int evaluated = 0;
            // Evaluate clear vacancy URLs first while keeping the interleaved order within each group.
            var pages = urls.values().stream()
                    .sorted(Comparator.comparing(url -> !VACANCY_PATH.matcher(URI.create(url).getPath()).find()))
                    .limit(settings.maxPages()).toList();
            for (String url : pages) {
                if (candidates.size() >= settings.maxRecommendations()) break;
                if (Instant.now().isAfter(deadline)) {
                    issues.add(new SearchIssue("LIMIT", "", "Достигнут лимит времени поиска."));
                    break;
                }
                Page page;
                try {
                    String hhId = hh.enabled() ? HhVacancySource.vacancyId(url) : null;
                    page = hhId == null ? pageReader.read(url, settings.maxPageChars()) : hh.read(hhId);
                    if (page == null) page = web.read(url);
                } catch (ApiException e) {
                    issues.add(new SearchIssue("READ", url, e.getMessage()));
                    continue;
                }
                if (page.inactive()) {
                    evaluated++;
                    rejectedUrls.add(url);
                    LOG.info("Поиск {}: отклонена страница {}. Вакансия закрыта или в архиве.",
                            runId, url.split("\\?", 2)[0]);
                    continue;
                }
                try {
                    var review = policy.review(profile.profile(), page, intelligence.analyze(profile.profile(), page));
                    evaluated++;
                    if (review.accepted()) candidates.add(new Candidate(page, review.analysis(), review.needsReview()));
                    else {
                        rejectedUrls.add(url);
                        LOG.info("Поиск {}: отклонена страница {}. {}", runId, url.split("\\?", 2)[0],
                                review.rejectionReason());
                    }
                } catch (ApiException e) {
                    issues.add(new SearchIssue("ANALYZE", url, e.getMessage()));
                }
            }
            var best = candidates.stream().sorted(
                            Comparator.comparing((Candidate c) -> c.analysis().availability() != Availability.OPEN)
                                    .thenComparing(Comparator.comparingInt((Candidate c) -> c.analysis().score()).reversed()))
                    .toList();
            var status = successfulQueries == 0 ? RunStatus.FAILED : issues.isEmpty() ? RunStatus.COMPLETE : RunStatus.PARTIAL;
            for (var issue : issues) {
                String pageUrl = switch (issue.stage()) {
                    case "READ", "ANALYZE" -> issue.reference().split("\\?", 2)[0];
                    default -> "";
                };
                LOG.warn("Поиск {}: {} {}. {}", runId, issue.stage(), pageUrl, issue.message());
            }
            var report = searches.save(profile, new SearchOutcome(runId, status, queries, urls.size(), evaluated,
                    rejectedUrls.size(), best, rejectedUrls, issues, started));
            LOG.info("Поиск {} завершён: статус={}, найдено={}, проверено={}, отклонено={}, рекомендовано={}, ошибок={}",
                    runId, status, urls.size(), evaluated, rejectedUrls.size(), best.size(), issues.size());
            return report;
        } finally {
            running.set(false);
        }
    }
}
