package org.example.careeragent.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.profile.ProfileRepository;
import org.example.careeragent.profile.ProfileService;
import org.example.careeragent.search.SearchRepository;
import org.example.careeragent.search.SearchModels.SearchReport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static org.example.careeragent.profile.ProfileModels.*;

@RestController
@RequestMapping("/miniapp/api")
@ConditionalOnExpression("!@environment.getProperty('career.telegram.token', '').isBlank()")
class MiniAppController {
    private final TelegramBot bot;
    private final String token;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final ProfileRepository profiles;
    private final ProfileService profileService;
    private final SearchRepository reports;
    private final ConcurrentHashMap<Long, Job> jobs = new ConcurrentHashMap<>();

    MiniAppController(TelegramBot bot, @Value("${career.telegram.token}") String token, ObjectMapper json,
                      JdbcTemplate jdbc, ProfileRepository profiles, ProfileService profileService,
                      SearchRepository reports) {
        this.bot = bot;
        this.token = token.strip();
        this.json = json;
        this.jdbc = jdbc;
        this.profiles = profiles;
        this.profileService = profileService;
        this.reports = reports;
    }

    record Resume(UUID id, int position, String title) {}
    record State(ProfileState active, List<Resume> resumes, Integer attempts, SearchReport latest) {}
    record City(String name) {}
    record Region(SearchRegion value) {}
    record Job(boolean running, String error) {}

    @ModelAttribute
    void noStore(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/state")
    State state(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data) {
        long id = user(data);
        var profile = profiles.get(bot.profileId(id));
        var entries = jdbc.query("SELECT profile_id, position FROM telegram_resume WHERE chat_id = ? ORDER BY position",
                (row, index) -> new Resume(UUID.fromString(row.getString(1)), row.getInt(2), ""), id);
        var resumes = entries.stream().map(e -> new Resume(e.id(), e.position(), profiles.get(e.id()).profile().goal())).toList();
        SearchReport latest = null;
        try {
            latest = reports.latestReport(profile);
        } catch (ApiException e) {
            if (e.status() != HttpStatus.NOT_FOUND) throw e;
        }
        return new State(profile, resumes, bot.attemptsLeft(id), latest);
    }

    @PostMapping("/resumes")
    UUID create(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data) {
        return bot.createResume(user(data));
    }

    @PostMapping("/resumes/{id}/select")
    void select(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data, @PathVariable UUID id) {
        bot.selectOwnedResume(user(data), id);
    }

    @PostMapping("/resume")
    ConversationResult upload(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data, @RequestPart MultipartFile file) {
        return profileService.importResume(bot.profileId(user(data)), file);
    }

    @PostMapping("/message")
    ConversationResult message(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data,
                               @jakarta.validation.Valid @RequestBody MessageRequest request) {
        return profileService.discuss(bot.profileId(user(data)), request);
    }

    @PostMapping("/confirm")
    void confirm(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data,
                 @jakarta.validation.Valid @RequestBody RevisionRequest request) {
        profileService.confirm(bot.profileId(user(data)), request);
    }

    @PostMapping("/region")
    void region(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data, @RequestBody Region request) {
        if (request.value() == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Выбери географию поиска.");
        profileService.selectSearchRegion(bot.profileId(user(data)), request.value());
    }

    @PostMapping("/city")
    void city(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data, @RequestBody City request) {
        if (request.name() == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Укажи город.");
        profileService.selectSearchCity(bot.profileId(user(data)), request.name());
    }

    @PostMapping("/search")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void search(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data) {
        long chat = user(data);
        UUID profile = bot.profileId(chat);
        jobs.compute(chat, (id, current) -> {
            if (current != null && current.running()) throw new ApiException(HttpStatus.CONFLICT, "Поиск уже запущен.");
            return new Job(true, null);
        });
        Thread.startVirtualThread(() -> {
            String error = null;
            try {
                bot.executeSearch(chat, profile);
            } catch (ApiException e) {
                error = e.getMessage();
            } catch (RuntimeException e) {
                error = "Поиск прервался. Попробуй ещё раз.";
            } finally {
                jobs.put(chat, new Job(false, error));
            }
        });
    }

    @GetMapping("/search")
    Job searchStatus(@RequestHeader(value = "X-Telegram-Init-Data", required = false) String data) {
        return jobs.getOrDefault(user(data), new Job(false, null));
    }

    private long user(String data) {
        long id = MiniAppAuth.authenticate(data, token, Instant.now(), json);
        if (!bot.allows(id)) throw new ApiException(HttpStatus.FORBIDDEN, "Доступ к бета-версии закрыт.");
        return id;
    }
}
