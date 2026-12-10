package org.example.careeragent.search;

import java.util.List;
import java.util.UUID;
import org.example.careeragent.profile.ProfileRepository;
import org.springframework.web.bind.annotation.*;
import static org.example.careeragent.search.SearchModels.*;

@RestController
@RequestMapping("/api/profiles/{profileId}")
public class SearchController {
    private final SearchService service;
    private final SearchRepository searches;
    private final ProfileRepository profiles;

    public SearchController(SearchService service, SearchRepository searches, ProfileRepository profiles) {
        this.service = service;
        this.searches = searches;
        this.profiles = profiles;
    }

    @PostMapping("/searches")
    public SearchReport search(@PathVariable UUID profileId) { return service.search(profileId); }

    @GetMapping("/searches/{runId}")
    public SearchReport report(@PathVariable UUID profileId, @PathVariable UUID runId) {
        return searches.getReport(profileId, runId);
    }

    @GetMapping("/recommendations")
    public List<Recommendation> recommendations(@PathVariable UUID profileId) {
        return searches.recommendations(profiles.get(profileId));
    }
}
