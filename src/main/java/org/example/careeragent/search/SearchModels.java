package org.example.careeragent.search;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SearchModels {
    private SearchModels() {}

    public enum Availability { OPEN, CLOSED, UNKNOWN }
    public enum Match { MATCH, MISMATCH, UNKNOWN }
    public enum RunStatus { COMPLETE, PARTIAL, FAILED }

    public record SearchPlan(@NotEmpty @Size(max = 8) List<@NotBlank @Size(max = 400) String> queries) {}
    public record SearchHit(String title, String url) {}
    public record Page(String url, String text, Instant fetchedAt, boolean truncated, boolean inactive) {
        public Page(String url, String text, Instant fetchedAt) { this(url, text, fetchedAt, false); }
        public Page(String url, String text, Instant fetchedAt, boolean truncated) {
            this(url, text, fetchedAt, truncated, VacancyAvailability.isInactive(text));
        }
    }
    public record Evidence(@NotBlank @Size(max = 1000) String explanation,
                           @Size(max = 500) String quote) {}
    public record ConstraintCheck(@Min(0) @Max(9) int index, @NotNull Match result,
                                  @NotNull @Size(max = 500) String quote) {}
    public record RegionCheck(@NotNull Match result, @Size(max = 500) String quote) {}

    public record VacancyAnalysis(
            @NotNull Boolean vacancy,
            @NotNull Boolean relevant,
            @Size(max = 500) String title,
            @NotNull @Size(max = 500) String employer,
            @NotNull Availability availability,
            @NotNull @Size(max = 500) String availabilityQuote,
            @NotNull @Min(0) @Max(100) Integer score,
            @NotNull @Size(max = 5) List<@NotNull @Valid Evidence> reasons,
            @NotNull @Size(max = 5) List<@NotNull @Valid Evidence> gaps,
            @NotNull @Size(max = 20) List<@NotBlank @Size(max = 1000) String> unknowns,
            @NotNull @Size(max = 10) List<@NotNull @Valid ConstraintCheck> constraints,
            @Size(max = 900) String summary,
            @Size(max = 500) String contact,
            @Size(max = 100) String contactName,
            @Size(max = 1000) String messageDraft,
            @Valid RegionCheck regionCheck) {
        public VacancyAnalysis(Boolean vacancy, Boolean relevant, String title, String employer,
                               Availability availability, String availabilityQuote, Integer score,
                               List<Evidence> reasons, List<Evidence> gaps, List<String> unknowns,
                               List<ConstraintCheck> constraints) {
            this(vacancy, relevant, title, employer, availability, availabilityQuote, score, reasons,
                    gaps, unknowns, constraints, null, null, null, null, null);
        }

        public VacancyAnalysis(Boolean vacancy, Boolean relevant, String title, String employer,
                               Availability availability, String availabilityQuote, Integer score,
                               List<Evidence> reasons, List<Evidence> gaps, List<String> unknowns,
                               List<ConstraintCheck> constraints, String summary, String contact,
                               String contactName, String messageDraft) {
            this(vacancy, relevant, title, employer, availability, availabilityQuote, score, reasons,
                    gaps, unknowns, constraints, summary, contact, contactName, messageDraft, null);
        }
    }

    public record Review(boolean accepted, boolean needsReview, VacancyAnalysis analysis, String rejectionReason) {}
    public record Candidate(Page page, VacancyAnalysis analysis, boolean needsReview) {}
    public record Recommendation(UUID id, String url, VacancyAnalysis analysis, Instant fetchedAt,
                                 boolean isNew, boolean needsReview) {}
    public record SearchIssue(String stage, String reference, String message) {}
    public record SearchReport(UUID id, UUID profileId, long profileRevision, RunStatus status,
                               List<String> queries, int discovered, int evaluated, int rejected,
                               List<Recommendation> recommendations, List<SearchIssue> issues,
                               Instant startedAt, Instant finishedAt) {}
    public record SearchOutcome(UUID id, RunStatus status, List<String> queries, int discovered,
                                int evaluated, int rejected, List<Candidate> candidates,
                                List<String> rejectedUrls, List<SearchIssue> issues, Instant startedAt) {}
}
