package org.example.careeragent.search;

import java.util.regex.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

final class VacancyAvailability {
    private static final Pattern SCHEMA = Pattern.compile(
            "(?is)<script\\b[^>]*\\btype\\s*=\\s*['\"]application/ld\\+json['\"][^>]*>(.*?)</script>");
    private static final Pattern POSTING = Pattern.compile("\"@type\"\\s*:\\s*\"JobPosting\"");
    private static final Pattern VALID_THROUGH = Pattern.compile("\"validThrough\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern INACTIVE = Pattern.compile(
            "(?iuU)\\b(?:вакансия\\s+(?:(?:была|уже|находится)\\s+)?"
                    + "(?:в архиве|перенесена в архив|архивирована|не опубликована|снята с публикации|закрыта)"
                    + "|архивная вакансия|вакансия (?:больше не актуальна|недоступна|удалена)"
                    + "|при[её]м откликов (?:заверш[её]н|закрыт|прекращ[её]н)"
                    + "|работодатель (?:уже )?закрыл вакансию"
                    + "|отклики (?:больше )?не принимаются"
                    + "|(?:this |the )?(?:job(?: posting)?|vacancy) (?:is |has been )?(?:closed|archived)"
                    + "|(?:no longer accepting|not accepting) applications)\\b");

    private VacancyAvailability() {}

    static boolean isInactive(String text) {
        return INACTIVE.matcher(text.replaceAll("(?U)\\s+", " ")).find();
    }

    static boolean hasPostingSchema(String html) {
        var scripts = SCHEMA.matcher(html);
        while (scripts.find()) {
            if (POSTING.matcher(scripts.group(1)).find()) return true;
        }
        return false;
    }

    static boolean isExpiredPosting(String html, Instant now) {
        var scripts = SCHEMA.matcher(html);
        while (scripts.find()) {
            String schema = scripts.group(1);
            var date = VALID_THROUGH.matcher(schema);
            if (!POSTING.matcher(schema).find() || !date.find()) continue;
            String value = date.group(1);
            try {
                return !OffsetDateTime.parse(value).toInstant().isAfter(now);
            } catch (DateTimeParseException ignored) {
                try {
                    return LocalDate.parse(value).isBefore(now.atZone(ZoneId.of("Europe/Moscow")).toLocalDate());
                } catch (DateTimeParseException invalid) {
                    return false;
                }
            }
        }
        return false;
    }
}
