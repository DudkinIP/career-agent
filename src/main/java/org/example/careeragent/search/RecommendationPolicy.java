package org.example.careeragent.search;

import java.util.ArrayList;
import java.util.HashSet;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.profile.ProfileModels.ProfileData;
import org.example.careeragent.profile.ProfileModels.SearchRegion;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import static org.example.careeragent.search.SearchModels.*;

@Component
public class RecommendationPolicy {
    private static final int MAX_VACANCY_AGE_DAYS = 30;
    private static final Pattern JUNIOR_OR_MIDDLE = Pattern.compile(
            "(?iuU)\\b(?:junior|middle|джун(?:иор)?|мидд?л)\\b");
    private static final Pattern SENIOR_OR_LEAD = Pattern.compile(
            "(?iuU)\\b(?:senior|lead|principal|staff|сеньор|сениор|старший|ведущий|тимлид)\\b");
    private static final Pattern RU_PUBLICATION_DATE = Pattern.compile(
            "(?iu)(?:опубликован[оа]?|размещен[оа]?|добавлен[оа]?|дата публикации|опубликована)\\s*[:—-]?\\s*(\\d{1,2})\\s+(января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря)(?:\\s+(20\\d{2}))?");
    public Review review(ProfileData profile, Page page, VacancyAnalysis analysis) {
        if (page.inactive()) return new Review(false, false, analysis, "Вакансия закрыта или в архиве.");
        if (!analysis.vacancy()) return new Review(false, false, analysis, "Страница не описывает отдельную вакансию.");
        var region = profile.searchRegion();
        if (region == null && isExplicitlyOutOfRussia(profile, page.text())) {
            return new Review(false, false, analysis, "География вакансии не подходит.");
        }
        if (region != null && region != SearchRegion.ANY) {
            var check = analysis.regionCheck();
            if (check == null || check.result() == Match.UNKNOWN || !hasQuote(page.text(), check.quote())) {
                return new Review(false, false, analysis, "Выбранная география не подтверждена карточкой.");
            }
            if (check.result() == Match.MISMATCH) {
                return new Review(false, false, analysis, "География вакансии не подходит.");
            }
        }
        if (JUNIOR_OR_MIDDLE.matcher(profile.goal()).find()
                && !SENIOR_OR_LEAD.matcher(profile.goal()).find()
                && SENIOR_OR_LEAD.matcher(analysis.title()).find()) {
            return new Review(false, false, analysis, "Уровень Senior или Lead выходит за рамки цели Junior/Middle.");
        }
        if (isExplicitlyStale(page.text(), page.fetchedAt().atZone(java.time.ZoneId.systemDefault()).toLocalDate())) {
            return new Review(false, false, analysis, "Вакансия опубликована больше 30 дней назад.");
        }
        var unknowns = new ArrayList<>(analysis.unknowns());
        var checks = new ArrayList<ConstraintCheck>();
        var indices = new HashSet<Integer>();
        for (var check : analysis.constraints()) {
            if (check.index() >= profile.hardRequirements().size() || !indices.add(check.index())) {
                throw invalid("Ответ модели содержит некорректные проверки обязательных условий.");
            }
            Match result = check.result();
            if (result != Match.UNKNOWN && !hasQuote(page.text(), check.quote())) result = Match.UNKNOWN;
            if (result == Match.UNKNOWN) {
                unknowns.add("Не подтверждено обязательное условие: " + profile.hardRequirements().get(check.index()));
            }
            checks.add(new ConstraintCheck(check.index(), result, result == Match.UNKNOWN ? "" : check.quote()));
        }
        if (indices.size() != profile.hardRequirements().size()) {
            throw invalid("Модель проверила не все обязательные условия.");
        }
        var reasons = analysis.reasons().stream().filter(e -> hasQuote(page.text(), e.quote())).toList();
        var gaps = analysis.gaps().stream().filter(e -> hasQuote(page.text(), e.quote())).toList();
        if (gaps.size() != analysis.gaps().size()) unknowns.add("Часть возможных несовпадений требует проверки.");
        var availability = analysis.availability();
        if (availability != Availability.UNKNOWN && !hasQuote(page.text(), analysis.availabilityQuote())) {
            availability = Availability.UNKNOWN;
        }
        if (availability == Availability.UNKNOWN) unknowns.add("Открыт ли приём откликов — не подтверждено.");
        if (page.truncated()) unknowns.add("Прочитана только начальная часть длинной страницы; условия могут быть неполными.");
        String contact = hasQuote(page.text(), analysis.contact()) ? analysis.contact().strip() : "";
        String name = hasQuote(contact, analysis.contactName()) ? analysis.contactName().strip() : "";
        String draft = analysis.messageDraft();
        if (draft != null && !draft.isBlank()) {
            String greeting = name.isEmpty() ? "Здравствуйте!" : "Здравствуйте, " + name + "!";
            draft = greeting + "\n\n" + draft.strip();
        }
        var reviewed = new VacancyAnalysis(true, analysis.relevant(), analysis.title(), analysis.employer(),
                availability, availability == Availability.UNKNOWN ? "" : analysis.availabilityQuote(),
                analysis.score(), reasons, gaps, unknowns.stream().distinct().toList(), checks,
                analysis.summary(), contact, name, draft, analysis.regionCheck());
        String rejectionReason = "";
        if (!analysis.relevant()) {
            rejectionReason = "Вакансия не соответствует карьерной цели.";
        } else if (checks.stream().anyMatch(c -> c.result() == Match.MISMATCH)) {
            rejectionReason = "Вакансия не соответствует обязательному условию.";
        } else if (availability == Availability.CLOSED) {
            rejectionReason = "Приём откликов закрыт.";
        }
        boolean accepted = rejectionReason.isEmpty();
        if (accepted && reasons.isEmpty()) {
            throw invalid(analysis.reasons().isEmpty() ? "Модель не обосновала рекомендацию."
                    : "Причина рекомендации не подтверждена текстом страницы.");
        }
        return new Review(accepted, page.truncated() || availability == Availability.UNKNOWN
                || gaps.size() != analysis.gaps().size()
                || checks.stream().anyMatch(c -> c.result() == Match.UNKNOWN), reviewed, rejectionReason);
    }

    private boolean isExplicitlyOutOfRussia(ProfileData profile, String text) {
        boolean russiaRequired = profile.hardRequirements().stream()
                .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("росси"));
        boolean russiaPreferred = profile.preferences().stream()
                .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("росси"));
        if (!russiaRequired && !russiaPreferred) return false;
        String value = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
        return value.contains("варшава") || value.contains("warsaw") || value.contains("warszawa")
                || value.contains("польша") || value.contains("poland")
                || value.contains("based in warsaw") || value.contains("location: poland");
    }

    private boolean isExplicitlyStale(String text, LocalDate fetchedDate) {
        Matcher matcher = RU_PUBLICATION_DATE.matcher(text);
        while (matcher.find()) {
            try {
                int day = Integer.parseInt(matcher.group(1));
                Month month = russianMonth(matcher.group(2));
                int year;
                if (matcher.group(3) != null) {
                    year = Integer.parseInt(matcher.group(3));
                } else {
                    year = fetchedDate.getYear();
                    if (month.getValue() > fetchedDate.getMonthValue()) year--;
                }
                LocalDate published = LocalDate.of(year, month, day);
                long age = ChronoUnit.DAYS.between(published, fetchedDate);
                if (age > MAX_VACANCY_AGE_DAYS) return true;
            } catch (RuntimeException ignored) {
                // Ignore dates that are not valid calendar dates.
            }
        }
        return false;
    }

    private Month russianMonth(String month) {
        return switch (month.toLowerCase(Locale.ROOT)) {
            case "января" -> Month.JANUARY;
            case "февраля" -> Month.FEBRUARY;
            case "марта" -> Month.MARCH;
            case "апреля" -> Month.APRIL;
            case "мая" -> Month.MAY;
            case "июня" -> Month.JUNE;
            case "июля" -> Month.JULY;
            case "августа" -> Month.AUGUST;
            case "сентября" -> Month.SEPTEMBER;
            case "октября" -> Month.OCTOBER;
            case "ноября" -> Month.NOVEMBER;
            case "декабря" -> Month.DECEMBER;
            default -> throw new IllegalArgumentException("Unknown month");
        };
    }

    private boolean hasQuote(String text, String quote) {
        return quote != null && !quote.isBlank() && normalizeWhitespace(text).contains(normalizeWhitespace(quote));
    }

    private String normalizeWhitespace(String value) {
        return value.replaceAll("(?U)\\s+", " ").strip();
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_GATEWAY, message);
    }
}
