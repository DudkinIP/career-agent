package org.example.careeragent.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("career.ai")
public record AiProperties(boolean enabled, String baseUrl, String completionsPath,
                           String apiKey, String model, Duration timeout) {
    @Override
    public String toString() {
        return "AiProperties[enabled=" + enabled + ", model=" + model + "]";
    }
}
