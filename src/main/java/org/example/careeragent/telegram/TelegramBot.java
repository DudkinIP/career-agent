package org.example.careeragent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.config.SearchProperties;
import org.example.careeragent.profile.ProfileRepository;
import org.example.careeragent.profile.ProfileService;
import org.example.careeragent.search.SearchRepository;
import org.example.careeragent.search.SearchModels.SearchReport;
import org.example.careeragent.search.SearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.example.careeragent.profile.ProfileModels.*;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnExpression("!@environment.getProperty('career.telegram.token', '').isBlank()")
class TelegramBot {
    private static final Logger LOG = LoggerFactory.getLogger(TelegramBot.class);
    private static final int BETA_SEARCH_LIMIT = 2;
    private enum Screen { MAIN, RESUMES, EDITING, CITY }
    private static final String HELP = """
            Пришли резюме в PDF или опиши, какую работу ищешь.
            /profile — показать профиль
            /confirm — подтвердить показанный профиль и начать поиск
            /search — повторить поиск по подтверждённому профилю
            /last — снова показать результаты последнего поиска
            /region — выбрать географию поиска
            /city — указать город в России
            """;
    private final TelegramClient telegram;
    private final long ownerChatId;
    private final Set<Long> allowedChatIds;
    private final boolean publicBeta;
    private final UUID configuredProfile;
    private final ProfileRepository profiles;
    private final ProfileService profileService;
    private final SearchService searchService;
    private final SearchRepository searchRepository;
    private final SearchProperties searchSettings;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private Thread worker;
    private final AtomicBoolean telegramSearchRunning = new AtomicBoolean();
    private final java.util.concurrent.ExecutorService searchWorker =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("telegram-search").factory());
    private final Map<Long, Long> shownRevisions = new HashMap<>();
    private final Map<Long, Screen> screens = new HashMap<>();

    TelegramBot(@Value("${career.telegram.token}") String token,
                @Value("${career.telegram.chat-id}") long chatId,
                @Value("${career.telegram.allowed-chat-ids:}") String allowedIds,
                @Value("${career.telegram.public-beta:false}") boolean publicBeta,
                @Value("${career.telegram.profile-id}") String profileId,
                ProfileRepository profiles, ProfileService profileService, SearchService searchService,
                SearchRepository searchRepository, SearchProperties searchSettings,
                JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.telegram = new TelegramClient(token.strip());
        this.ownerChatId = chatId;
        this.allowedChatIds = allowedChats(allowedIds, chatId);
        this.publicBeta = publicBeta;
        this.configuredProfile = profileId.isBlank() ? null : UUID.fromString(profileId.strip());
        this.profiles = profiles;
        this.profileService = profileService;
        this.searchService = searchService;
        this.searchRepository = searchRepository;
        this.searchSettings = searchSettings;
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @PostConstruct
    void start() {
        worker = Thread.ofVirtual().name("telegram-bot").start(this::poll);
    }

    @PreDestroy
    void stop() {
        worker.interrupt();
        searchWorker.shutdownNow();
    }

    private void poll() {
        long offset = 0;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                for (var update : telegram.updates(offset)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    offset = update.path("update_id").asLong() + 1;
                    var message = update.path("message");
                    var callback = update.path("callback_query");
                    if (isPrivateSender(message.path("chat"), message.path("from"))) {
                        handle(message.path("chat").path("id").asLong(), message);
                    } else if (isPrivateSender(callback.path("message").path("chat"), callback.path("from"))) {
                        handleCallback(callback.path("message").path("chat").path("id").asLong(), callback);
                    }
                }
            } catch (RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) return;
                // HTTP exceptions can contain a request URL with the bot token.
                LOG.warn("Telegram: ошибка обмена с Bot API ({})", e.getClass().getSimpleName());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private boolean isPrivateSender(JsonNode chat, JsonNode from) {
        long id = chat.path("id").asLong();
        return "private".equals(chat.path("type").asText())
                && allows(id) && id == from.path("id").asLong();
    }

    boolean allows(long id) { return id > 0 && (publicBeta || allowedChatIds.contains(id)); }

    static Set<Long> allowedChats(String value, long owner) {
        if (value.isBlank()) return owner > 0 ? Set.of(owner) : Set.of();
        return Arrays.stream(value.split(",", -1)).map(String::strip).map(id -> {
            if (!id.matches("[1-9][0-9]{0,15}")) {
                throw new IllegalArgumentException("TELEGRAM_ALLOWED_CHAT_IDS: укажите положительные Telegram ID через запятую.");
            }
            return Long.parseLong(id);
        }).collect(Collectors.toUnmodifiableSet());
    }

    private void handleCallback(long chatId, JsonNode callback) {
        telegram.answerCallback(callback.path("id").asText());
        String action = callback.path("data").asText("");
        if (action.startsWith("menu:") || action.startsWith("resume:")) {
            try {
                if (action.equals("resume:new")) {
                    addResume(chatId);
                } else if (action.startsWith("resume:")) {
                    selectResume(chatId, UUID.fromString(action.substring("resume:".length())));
                } else {
                    handleText(chatId, com.fasterxml.jackson.databind.node.MissingNode.getInstance(),
                            "/" + action.substring("menu:".length()));
                }
            } catch (ApiException e) {
                send(chatId, e.getMessage());
            } catch (IllegalArgumentException e) {
                send(chatId, "Открой меню заново через /menu.");
            }
            return;
        }
        if (action.startsWith("region:")) {
            try {
                var region = SearchRegion.valueOf(action.substring("region:".length()));
                var updated = profileService.selectSearchRegion(profileId(chatId), region);
                shownRevisions.remove(chatId);
                send(chatId, "География поиска: " + region.label() + ". "
                        + (updated.confirmed() ? "Для запуска отправь /search." : "Проверь профиль через /profile."));
            } catch (ApiException e) {
                send(chatId, e.getMessage());
            } catch (IllegalArgumentException e) {
                send(chatId, "Выбери географию через /region.");
            }
            return;
        }
        String[] data = action.split(":", -1);
        if (data.length != 3 || !data[0].equals("draft")) return;
        try {
            var profile = profiles.get(profileId(chatId));
            var report = searchRepository.getReport(profile.id(), UUID.fromString(data[1]));
            if (!profile.confirmed() || profile.revision() != report.profileRevision()) {
                send(chatId, "Профиль изменился после этой подборки. Запусти /search по актуальной версии.");
                return;
            }
            int index = Integer.parseInt(data[2]);
            if (index < 0 || index >= report.recommendations().size()) return;
            var analysis = report.recommendations().get(index).analysis();
            if (analysis.messageDraft() != null && !analysis.messageDraft().isBlank()) {
                send(chatId, analysis.messageDraft());
            }
        } catch (ApiException e) {
            send(chatId, e.getMessage());
        } catch (IllegalArgumentException e) {
            send(chatId, "Не удалось открыть черновик.");
        }
    }

    private void handle(long chatId, JsonNode message) {
        handleText(chatId, message, message.path("text").asText("").strip());
    }

    private void handleText(long chatId, JsonNode message, String text) {
        String command = text.split("\\s", 2)[0].split("@", 2)[0];
        if ("/start".equals(command) || "/help".equals(command)) {
            showMenu(chatId);
            return;
        }
        try {
            var profile = profiles.get(profileId(chatId));
            switch (command) {
                case "/menu" -> showMenu(chatId);
                case "/resumes" -> showResumes(chatId);
                case "/editresume" -> {
                    screens.put(chatId, Screen.EDITING);
                    send(chatId, "Пришли PDF или напиши, что изменить в активном резюме.");
                }
                case "/profile" -> showProfile(chatId, profile);
                case "/region" -> {
                    var buttons = Arrays.stream(SearchRegion.values())
                            .map(region -> java.util.List.of(button(region.label(), "region:" + region.name())))
                            .collect(Collectors.toCollection(ArrayList::new));
                    buttons.add(java.util.List.of(button("Указать город в России", "menu:city")));
                    telegram.sendMenu(chatId, "Где искать вакансии?\nСейчас: " + regionLabel(profile), buttons);
                }
                case "/city" -> {
                    String[] parts = text.split("\\s+", 2);
                    if (parts.length == 2) saveCity(chatId, profile.id(), parts[1]);
                    else {
                        screens.put(chatId, Screen.CITY);
                        send(chatId, "Напиши город в России, например Казань. Чтобы сбросить город, отправь /city -.");
                    }
                }
                case "/confirm" -> {
                    Long shownRevision = shownRevisions.get(chatId);
                    if (shownRevision == null || shownRevision != profile.revision()) {
                        send(chatId, "Профиль нужно проверить перед подтверждением. Ниже его актуальная версия.");
                        showProfile(chatId, profile);
                        return;
                    }
                    var confirmed = profileService.confirm(profile.id(), new RevisionRequest(shownRevision));
                    shownRevisions.put(chatId, confirmed.revision());
                    search(chatId, confirmed.id());
                }
                case "/search" -> search(chatId, profile.id());
                case "/last" -> showReport(chatId, searchRepository.latestReport(profile));
                default -> {
                    if (screens.get(chatId) == Screen.CITY && !text.isBlank() && !command.startsWith("/")) {
                        saveCity(chatId, profile.id(), text);
                        return;
                    }
                    if (screens.get(chatId) == Screen.RESUMES && !command.startsWith("/")) {
                        send(chatId, "Выбери резюме кнопкой или нажми «Добавить резюме».");
                        return;
                    }
                    if (message.hasNonNull("document")) {
                        importResume(chatId, profile, message.path("document"));
                    } else if (!text.isBlank() && !command.startsWith("/")) {
                        showConversation(chatId, profileService.discuss(profile.id(), new MessageRequest(profile.revision(), text)));
                    } else {
                        send(chatId, HELP);
                    }
                }
            }
        } catch (ApiException e) {
            send(chatId, e.getMessage());
        } catch (RuntimeException e) {
            LOG.warn("Telegram: не удалось обработать сообщение ({})", e.getClass().getSimpleName());
            send(chatId, "Не удалось обработать запрос. Повтори команду позже.");
        }
    }

    synchronized UUID profileId(long chatId) {
        return transactions.execute(status -> jdbc.query("SELECT profile_id FROM telegram_profile WHERE chat_id = ?",
                (row, index) -> UUID.fromString(row.getString(1)), chatId).stream().findFirst().orElseGet(() -> {
                    UUID id = configuredProfile != null && chatId == ownerChatId
                            ? profiles.get(configuredProfile).id() : profiles.create().id();
                    jdbc.update("INSERT INTO telegram_profile(chat_id, profile_id) VALUES (?, ?)",
                            chatId, id.toString());
                    jdbc.update("INSERT INTO telegram_resume(chat_id, profile_id, position) VALUES (?, ?, 1)",
                            chatId, id.toString());
                    return id;
                }));
    }

    private void showMenu(long chatId) {
        var active = profiles.get(profileId(chatId));
        screens.put(chatId, Screen.MAIN);
        int used = jdbc.queryForObject("SELECT searches_used FROM telegram_profile WHERE chat_id = ?", Integer.class, chatId);
        String goal = active.profile().goal();
        if (goal.length() > 140) goal = goal.substring(0, 139) + "…";
        telegram.sendMenu(chatId, "Активное резюме: " + (goal.isBlank() ? "без названия" : goal)
                + "\nПопыток поиска осталось: " + (chatId == ownerChatId ? "без ограничений" : BETA_SEARCH_LIMIT - used),
                java.util.List.of(
                        java.util.List.of(button("Резюме", "menu:resumes"), button("Править", "menu:editresume")),
                        java.util.List.of(button("Профиль", "menu:profile"), button("Подтвердить", "menu:confirm")),
                        java.util.List.of(button("Поиск", "menu:search"), button("Последняя подборка", "menu:last")),
                        java.util.List.of(button("География", "menu:region"))));
    }

    private void showResumes(long chatId) {
        UUID active = profileId(chatId);
        var rows = jdbc.query("""
                SELECT profile_id, position FROM telegram_resume WHERE chat_id = ? ORDER BY position
                """, (row, index) -> {
            UUID id = UUID.fromString(row.getString("profile_id"));
            String goal = profiles.get(id).profile().goal();
            if (goal.length() > 34) goal = goal.substring(0, 33) + "…";
            String label = "Резюме " + row.getInt("position") + (goal.isBlank() ? "" : " · " + goal);
            return java.util.List.of(button((id.equals(active) ? "✓ " : "") + label, "resume:" + id));
        }, chatId);
        rows.add(java.util.List.of(button("Добавить резюме", "resume:new")));
        rows.add(java.util.List.of(button("Назад", "menu:menu")));
        screens.put(chatId, Screen.RESUMES);
        telegram.sendMenu(chatId, "Выбери активное резюме.", rows);
    }

    private void addResume(long chatId) {
        createResume(chatId);
        shownRevisions.remove(chatId);
        screens.put(chatId, Screen.EDITING);
        send(chatId, "Новое резюме выбрано. Пришли PDF или опиши опыт и цели.");
    }

    UUID createResume(long chatId) {
        profileId(chatId);
        return transactions.execute(status -> {
            jdbc.queryForObject("SELECT chat_id FROM telegram_profile WHERE chat_id = ? FOR UPDATE", Long.class, chatId);
            int position = jdbc.queryForObject("SELECT MAX(position) FROM telegram_resume WHERE chat_id = ?",
                    Integer.class, chatId) + 1;
            UUID id = profiles.create().id();
            jdbc.update("INSERT INTO telegram_resume(chat_id, profile_id, position) VALUES (?, ?, ?)",
                    chatId, id.toString(), position);
            selectOwnedResume(chatId, id);
            return id;
        });
    }

    private void selectResume(long chatId, UUID id) {
        selectOwnedResume(chatId, id);
        shownRevisions.remove(chatId);
        showMenu(chatId);
    }

    void selectOwnedResume(long chatId, UUID id) {
        int changed = jdbc.update("""
                UPDATE telegram_profile SET profile_id = ? WHERE chat_id = ?
                AND EXISTS (SELECT 1 FROM telegram_resume WHERE chat_id = ? AND profile_id = ?)
                """, id.toString(), chatId, chatId, id.toString());
        if (changed == 0) throw new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "Резюме не найдено.");
    }

    private static Map<String, String> button(String text, String callback) {
        return Map.of("text", text, "callback_data", callback);
    }

    private void importResume(long chatId, ProfileState profile, JsonNode document) {
        if (!document.path("file_name").asText("").toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")
                || document.path("file_size").asLong() > TelegramClient.MAX_PDF_BYTES) {
            send(chatId, "Пришли резюме в PDF размером до 10 МБ.");
            return;
        }
        send(chatId, "Читаю резюме…");
        showConversation(chatId, profileService.importResume(profile.id(),
                telegram.downloadPdf(document.path("file_id").asText())));
    }

    private void showConversation(long chatId, ConversationResult result) {
        send(chatId, (result.reply() + "\n" + String.join("\n", result.questions())).strip());
        showProfile(chatId, result.state());
    }

    private void showProfile(long chatId, ProfileState state) {
        var profile = state.profile();
        send(chatId, """
                %s
                Цель: %s
                Опыт: %s
                Навыки: %s
                Обязательные условия: %s
                Предпочтения: %s
                География поиска: %s

                %s
                """.formatted(state.confirmed() ? "Профиль подтверждён" : "Черновик профиля",
                profile.goal(), profile.experience(), String.join(", ", profile.skills()),
                String.join(", ", profile.hardRequirements()), String.join(", ", profile.preferences()), regionLabel(state),
                state.confirmed() ? "/search — искать вакансии" : "/confirm — подтвердить и искать вакансии"));
        shownRevisions.put(chatId, state.revision());
    }

    private String regionLabel(ProfileState state) {
        var region = state.profile().searchRegion();
        if (region == null) return "по условиям профиля";
        return state.profile().searchCity() == null ? region.label() : region.label() + " · " + state.profile().searchCity();
    }

    private void saveCity(long chatId, UUID profileId, String city) {
        var updated = profileService.selectSearchCity(profileId, city);
        screens.put(chatId, Screen.MAIN);
        shownRevisions.remove(chatId);
        send(chatId, "География поиска: " + regionLabel(updated) + ". "
                + (updated.confirmed() ? "Для запуска отправь /search." : "Проверь профиль через /profile."));
    }

    private void search(long chatId, UUID profileId) {
        if (!telegramSearchRunning.compareAndSet(false, true)) {
            send(chatId, "Поиск уже идёт. Пока можно открыть меню или переключить резюме.");
            return;
        }
        searchWorker.execute(() -> {
            try {
                runSearch(chatId, profileId);
            } catch (ApiException e) {
                send(chatId, e.getMessage());
            } catch (RuntimeException e) {
                LOG.warn("Telegram: не удалось завершить поиск ({})", e.getClass().getSimpleName());
            } finally {
                telegramSearchRunning.set(false);
            }
        });
    }

    private void runSearch(long chatId, UUID profileId) {
        try {
            send(chatId, "Ищу до %d подходящих вакансий. Это может занять несколько минут."
                    .formatted(searchSettings.maxRecommendations()));
        } catch (RestClientException e) {
            LOG.warn("Telegram: уведомление о начале поиска не доставлено ({})", e.getClass().getSimpleName());
        }
        showReport(chatId, executeSearch(chatId, profileId));
    }

    Integer attemptsLeft(long chatId) {
        return chatId == ownerChatId ? null : BETA_SEARCH_LIMIT - jdbc.queryForObject(
                "SELECT searches_used FROM telegram_profile WHERE chat_id = ?", Integer.class, chatId);
    }

    SearchReport executeSearch(long chatId, UUID profileId) {
        if (!profiles.get(profileId).confirmed()) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "Сначала подтверди активное резюме.");
        }
        boolean limited = chatId != ownerChatId;
        if (limited && jdbc.update("UPDATE telegram_profile SET searches_used = searches_used + 1 "
                + "WHERE chat_id = ? AND searches_used < ?", chatId, BETA_SEARCH_LIMIT) == 0) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "Две попытки бета-теста использованы.");
        }
        SearchReport report;
        try {
            report = searchService.search(profileId);
        } catch (RuntimeException e) {
            if (limited) refundSearch(chatId);
            throw e;
        }
        if (limited && report.status() == org.example.careeragent.search.SearchModels.RunStatus.FAILED) refundSearch(chatId);
        return report;
    }

    private void refundSearch(long chatId) {
        jdbc.update("UPDATE telegram_profile SET searches_used = searches_used - 1 WHERE chat_id = ? AND searches_used > 0", chatId);
    }

    private void showReport(long chatId, SearchReport report) {
        try {
            sendReport(chatId, report);
        } catch (RestClientException e) {
            LOG.warn("Telegram: доставка отчёта {} прервана ({})", report.id(), e.getClass().getSimpleName());
            send(chatId, "Отчёт сохранён. Если карточки пришли не все, отправь /last.");
        }
    }

    private void sendReport(long chatId, SearchReport report) {
        send(chatId, "Проверено страниц: %d. Не прошли отбор: %d. Подходящих вакансий: %d из %d.\nОтчёт: %s"
                .formatted(report.evaluated(), report.rejected(), report.recommendations().size(),
                        searchSettings.maxRecommendations(), report.id()));
        for (int i = 0; i < report.recommendations().size(); i++) {
            var item = report.recommendations().get(i);
            var analysis = item.analysis();
            var buttons = new ArrayList<Map<String, String>>();
            buttons.add(Map.of("text", "Открыть вакансию", "url", item.url()));
            if (analysis.messageDraft() != null && !analysis.messageDraft().isBlank()) {
                buttons.add(Map.of("text", "Черновик", "callback_data", "draft:" + report.id() + ":" + i));
            }
            telegram.sendCard(chatId, TelegramVacancyCard.render(item), buttons);
        }
        if (!report.issues().isEmpty()) {
            var issues = report.issues().stream().map(issue -> "• " + issue.message()).distinct().toList();
            send(chatId, "Ошибки при поиске (%d):\n%s".formatted(report.issues().size(), String.join("\n", issues)));
        }
    }

    private void send(long chatId, String text) {
        telegram.send(chatId, text);
    }
}
