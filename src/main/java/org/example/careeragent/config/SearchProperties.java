package org.example.careeragent.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("career.search")
public record SearchProperties(String baseUrl, String apiKey,
                               @Min(1) @Max(8) int maxQueries,
                               @Min(1) @Max(20) int resultsPerQuery,
                               @Min(1) @Max(80) int maxPages,
                               @Min(1000) @Max(50000) int maxPageChars,
                               @Min(1) @Max(10) int maxRecommendations,
                               @NotNull Duration timeout) {
    @Override
    public String toString() {
        return "SearchProperties[maxQueries=" + maxQueries + ", maxPages=" + maxPages + "]";
    }
}
