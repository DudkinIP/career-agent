package org.example.careeragent.telegram;

import org.example.careeragent.search.SearchModels.Recommendation;
import org.springframework.web.util.HtmlUtils;

final class TelegramVacancyCard {
    private TelegramVacancyCard() {}

    static String render(Recommendation vacancy) {
        var analysis = vacancy.analysis();
        var card = new StringBuilder("<b>").append(escape(analysis.title(), 220)).append("</b>");
        if (!analysis.employer().isBlank()) card.append("\n").append(escape(analysis.employer(), 160));
        card.append("\n<i>Совпадение ").append(analysis.score()).append("/100</i>");
        switch (analysis.availability()) {
            case OPEN -> card.append(" · Отклики открыты");
            case UNKNOWN -> card.append(" · Приём откликов нужно проверить");
            case CLOSED -> card.append(" · Отклики закрыты");
        }
        section(card, "", analysis.summary(), 700);
        analysis.reasons().stream().findFirst().ifPresent(reason ->
                section(card, "Подходит", reason.explanation(), 250));
        analysis.gaps().stream().findFirst().ifPresent(gap ->
                section(card, "Несовпадение", gap.explanation(), 250));
        analysis.unknowns().stream().filter(value -> !value.startsWith("Открыт ли приём откликов"))
                .limit(2).forEach(value -> section(card, "Уточнить", value, 180));
        section(card, "Контакт", analysis.contact(), 300);
        return card.toString();
    }

    private static void section(StringBuilder card, String label, String value, int limit) {
        if (value == null || value.isBlank()) return;
        card.append("\n\n");
        if (!label.isEmpty()) card.append("<b>").append(label).append("</b>\n");
        card.append(escape(value, limit));
    }

    private static String escape(String value, int limit) {
        String clean = value.strip();
        if (clean.length() > limit) {
            int end = Character.isHighSurrogate(clean.charAt(limit - 1)) ? limit - 1 : limit;
            clean = clean.substring(0, end).stripTrailing() + "…";
        }
        return HtmlUtils.htmlEscape(clean, "UTF-8");
    }
}
