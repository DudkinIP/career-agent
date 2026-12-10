package org.example.careeragent.profile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ProfileModels {
    private ProfileModels() {}

    public enum SearchRegion {
        RUSSIA("Россия"), ABROAD("За пределами России"), ANY("Везде");

        private final String label;

        SearchRegion(String label) { this.label = label; }

        public String label() { return label; }
    }

    public record ProfileData(
            @NotNull @Size(max = 2000) String goal,
            @NotNull @Size(max = 12000) String experience,
            @NotNull @Size(max = 50) List<@NotBlank @Size(max = 300) String> skills,
            @NotNull @Size(max = 10) List<@NotBlank @Size(max = 500) String> hardRequirements,
            @NotNull @Size(max = 20) List<@NotBlank @Size(max = 500) String> preferences,
            SearchRegion searchRegion,
            @Size(max = 100) String searchCity) {
        public ProfileData(String goal, String experience, List<String> skills,
                           List<String> hardRequirements, List<String> preferences) {
            this(goal, experience, skills, hardRequirements, preferences, null, null);
        }

        public ProfileData(String goal, String experience, List<String> skills,
                           List<String> hardRequirements, List<String> preferences, SearchRegion region) {
            this(goal, experience, skills, hardRequirements, preferences, region, null);
        }

        public ProfileData withSearchRegion(SearchRegion region) {
            return withSearchLocation(region, region == SearchRegion.RUSSIA ? searchCity : null);
        }

        public ProfileData withSearchLocation(SearchRegion region, String city) {
            return new ProfileData(goal, experience, skills, hardRequirements, preferences, region, city);
        }

        public static ProfileData empty() {
            return new ProfileData("", "", List.of(), List.of(), List.of());
        }
    }

    public record Message(String role, String text) {}

    public record ProfileState(UUID id, long revision, boolean confirmed, ProfileData profile,
                               List<Message> messages, Instant createdAt, Instant updatedAt) {}

    public record ProfileProposal(@NotNull @Valid ProfileData profile,
                                  @NotBlank @Size(max = 6000) String reply,
                                  @NotNull @Size(max = 5) List<@NotBlank @Size(max = 500) String> questions) {}

    public record MessageRequest(@Min(0) long revision, @NotBlank @Size(max = 12000) String text) {}
    public record UpdateRequest(@Min(0) long revision, @NotNull @Valid ProfileData profile) {}
    public record RevisionRequest(@Min(0) long revision) {}
    public record ConversationResult(ProfileState state, String reply, List<String> questions) {}
}
