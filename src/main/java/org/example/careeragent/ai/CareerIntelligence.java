package org.example.careeragent.ai;

import java.util.List;
import org.example.careeragent.profile.ProfileModels.*;
import org.example.careeragent.search.SearchModels.*;

public interface CareerIntelligence {
    default void requireAvailable() {}
    ProfileProposal discuss(ProfileData profile, List<Message> messages);
    ProfileProposal fromResume(String resumeText);
    SearchPlan plan(ProfileData profile);
    VacancyAnalysis analyze(ProfileData profile, Page page);
}
