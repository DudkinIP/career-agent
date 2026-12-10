package org.example.careeragent.search;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.persistence.JsonCodec;
import org.example.careeragent.profile.ProfileModels.ProfileState;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import static org.example.careeragent.search.SearchModels.*;

@Repository
public class SearchRepository {
    private final JdbcTemplate jdbc;
    private final JsonCodec json;

    public SearchRepository(JdbcTemplate jdbc, JsonCodec json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public SearchReport save(ProfileState profile, SearchOutcome outcome) {
        // Network/model calls run outside this short transaction. Do not publish a stale profile's results.
        Long revision = jdbc.queryForObject("SELECT revision FROM search_profile WHERE id = ? FOR UPDATE",
                Long.class, profile.id().toString());
        if (revision == null || revision != profile.revision()) {
            throw new ApiException(HttpStatus.CONFLICT, "Профиль изменился во время поиска. Запустите поиск с новой версией.");
        }
        for (String url : outcome.rejectedUrls()) {
            jdbc.update("DELETE FROM recommendation WHERE profile_id = ? AND vacancy_id = ?",
                    profile.id().toString(), UrlNormalizer.id(url));
        }
        var recommendations = new ArrayList<Recommendation>();
        for (var candidate : outcome.candidates()) {
            String vacancyId = UrlNormalizer.id(candidate.page().url());
            var previous = jdbc.queryForList("SELECT id FROM recommendation WHERE profile_id = ? AND vacancy_id = ?",
                    String.class, profile.id().toString(), vacancyId);
            UUID id = previous.isEmpty() ? UUID.randomUUID() : UUID.fromString(previous.getFirst());
            int updated = jdbc.update("UPDATE vacancy SET content = ?, fetched_at = ? WHERE id = ?",
                    candidate.page().text(), candidate.page().fetchedAt().toString(), vacancyId);
            if (updated == 0) {
                jdbc.update("INSERT INTO vacancy(id, url, content, fetched_at) VALUES (?, ?, ?, ?)",
                        vacancyId, candidate.page().url(), candidate.page().text(), candidate.page().fetchedAt().toString());
            }
            if (previous.isEmpty()) {
                jdbc.update("""
                        INSERT INTO recommendation(id, profile_id, vacancy_id, profile_revision, analysis_json, fetched_at, needs_review, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, id.toString(), profile.id().toString(), vacancyId, profile.revision(),
                        json.write(candidate.analysis()), candidate.page().fetchedAt().toString(), candidate.needsReview(), Instant.now().toString());
            } else {
                jdbc.update("UPDATE recommendation SET profile_revision = ?, analysis_json = ?, fetched_at = ?, needs_review = ?, updated_at = ? WHERE id = ?",
                        profile.revision(), json.write(candidate.analysis()), candidate.page().fetchedAt().toString(),
                        candidate.needsReview(), Instant.now().toString(), id.toString());
            }
            recommendations.add(new Recommendation(id, candidate.page().url(), candidate.analysis(),
                    candidate.page().fetchedAt(), previous.isEmpty(), candidate.needsReview()));
        }
        var report = new SearchReport(outcome.id(), profile.id(), profile.revision(), outcome.status(), outcome.queries(),
                outcome.discovered(), outcome.evaluated(), outcome.rejected(), recommendations,
                outcome.issues(), outcome.startedAt(), Instant.now());
        jdbc.update("INSERT INTO search_run(id, profile_id, profile_revision, report_json, created_at) VALUES (?, ?, ?, ?, ?)",
                report.id().toString(), profile.id().toString(), profile.revision(), json.write(report), report.startedAt().toString());
        return report;
    }

    public SearchReport getReport(UUID profileId, UUID runId) {
        return jdbc.query("SELECT report_json FROM search_run WHERE id = ? AND profile_id = ?",
                        (rs, row) -> json.read(rs.getString(1), SearchReport.class), runId.toString(), profileId.toString())
                .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Результат поиска не найден."));
    }

    public SearchReport latestReport(ProfileState profile) {
        return jdbc.query("""
                SELECT report_json FROM search_run WHERE profile_id = ? AND profile_revision = ?
                ORDER BY created_at DESC, id DESC LIMIT 1
                """, (rs, row) -> json.read(rs.getString(1), SearchReport.class),
                profile.id().toString(), profile.revision()).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Для текущей версии профиля пока нет сохранённого поиска."));
    }

    public List<Recommendation> recommendations(ProfileState profile) {
        if (!profile.confirmed()) return List.of();
        return jdbc.query("""
                SELECT r.id, r.analysis_json, v.url, r.fetched_at, r.needs_review FROM recommendation r
                JOIN vacancy v ON v.id = r.vacancy_id WHERE r.profile_id = ? AND r.profile_revision = ?
                """, (rs, row) -> {
            var analysis = json.read(rs.getString("analysis_json"), VacancyAnalysis.class);
            boolean needsReview = rs.getBoolean("needs_review");
            return new Recommendation(UUID.fromString(rs.getString("id")), rs.getString("url"), analysis,
                    Instant.parse(rs.getString("fetched_at")), false, needsReview);
        }, profile.id().toString(), profile.revision()).stream()
                .sorted(Comparator.comparing((Recommendation r) -> r.analysis().availability() != Availability.OPEN)
                        .thenComparing(Comparator.comparingInt((Recommendation r) -> r.analysis().score()).reversed()))
                .toList();
    }
}
