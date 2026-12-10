package org.example.careeragent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.example.careeragent.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.HttpServerErrorException;

final class TelegramClient {
    static final int MAX_PDF_BYTES = 10_000_000;
    private static final String BASE = "https://api.telegram.org";
    private static final int MESSAGE_LIMIT = 4000;
    private static final long SEND_INTERVAL = Duration.ofMillis(1100).toNanos();
    private final RestClient client;
    private final String token;
    private long lastSend = System.nanoTime() - SEND_INTERVAL;

    TelegramClient(String token) {
        if (!token.matches("[0-9]+:[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Проверьте формат TELEGRAM_BOT_TOKEN.");
        }
        this.token = token;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(Duration.ofSeconds(40));
        client = RestClient.builder().requestFactory(factory).build();
    }

    JsonNode updates(long offset) {
        return call("getUpdates", Map.of("offset", offset, "timeout", 25,
                "allowed_updates", List.of("message", "callback_query")));
    }

    void sendCard(long chatId, String html, List<Map<String, String>> buttons) {
        sendMessage(Map.of("chat_id", chatId, "text", html, "parse_mode", "HTML",
                "link_preview_options", Map.of("is_disabled", true),
                "reply_markup", Map.of("inline_keyboard", List.of(buttons))));
    }

    void sendMenu(long chatId, String text, List<List<Map<String, String>>> buttons) {
        sendMessage(Map.of("chat_id", chatId, "text", text, "reply_markup", Map.of("inline_keyboard", buttons)));
    }

    void answerCallback(String id) {
        call("answerCallbackQuery", Map.of("callback_query_id", id));
    }

    void send(long chatId, String text) {
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + MESSAGE_LIMIT, text.length());
            if (end < text.length()) {
                int lineBreak = text.lastIndexOf('\n', end - 1);
                if (lineBreak > start + MESSAGE_LIMIT / 2) end = lineBreak + 1;
                if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
            }
            sendMessage(Map.of("chat_id", chatId, "text", text.substring(start, end),
                    "link_preview_options", Map.of("is_disabled", true)));
            start = end;
        }
    }

    private void sendMessage(Map<String, ?> body) {
        try {
            waitForSendSlot();
            call("sendMessage", body);
        } catch (ResourceAccessException | HttpServerErrorException e) {
            if (Thread.currentThread().isInterrupted()) throw e;
            waitForSendSlot();
            call("sendMessage", body);
        }
    }

    private synchronized void waitForSendSlot() {
        long delay = SEND_INTERVAL - (System.nanoTime() - lastSend);
        try {
            if (delay > 0) Thread.sleep(Duration.ofNanos(delay));
            lastSend = System.nanoTime();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Telegram sender stopped", e);
        }
    }

    byte[] downloadPdf(String fileId) {
        String path = call("getFile", Map.of("file_id", fileId)).path("file_path").asText("");
        if (!path.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*(?:\\.[A-Za-z0-9_-]+)?")) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Telegram не вернул путь к PDF.");
        }
        return client.get().uri(URI.create(BASE + "/file/bot" + token + "/" + path)).exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Не удалось скачать PDF из Telegram.");
            }
            return response.getBody().readNBytes(MAX_PDF_BYTES + 1);
        });
    }

    private JsonNode call(String method, Map<String, ?> body) {
        var reply = client.post().uri(URI.create(BASE + "/bot" + token + "/" + method))
                .body(body).retrieve().body(JsonNode.class);
        if (reply == null || !reply.path("ok").asBoolean() || !reply.hasNonNull("result")) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Telegram API вернул ошибку.");
        }
        return reply.get("result");
    }
}
