package org.example.careeragent.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.example.careeragent.api.ApiException;
import org.springframework.http.HttpStatus;

final class MiniAppAuth {
    private MiniAppAuth() {}

    static long authenticate(String data, String token, Instant now, ObjectMapper json) {
        try {
            if (data == null || data.length() > 8192) throw denied();
            var fields = new TreeMap<String, String>();
            for (String pair : data.split("&")) {
                int separator = pair.indexOf('=');
                if (separator < 1) throw denied();
                String name = URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8);
                if (fields.putIfAbsent(name, value) != null) throw denied();
            }
            String hash = fields.remove("hash");
            if (hash == null || !hash.matches("[a-fA-F0-9]{64}")) throw denied();
            String authenticated = fields.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining("\n"));
            byte[] secret = hmac("WebAppData".getBytes(StandardCharsets.UTF_8), token);
            if (!MessageDigest.isEqual(HexFormat.of().parseHex(hash), hmac(secret, authenticated))) throw denied();
            long timestamp = Long.parseLong(fields.get("auth_date"));
            if (timestamp < now.getEpochSecond() - 43200 || timestamp > now.getEpochSecond() + 60) throw denied();
            String user = fields.get("user");
            if (user == null) throw denied();
            var id = json.readTree(user).path("id");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) throw denied();
            return id.longValue();
        } catch (IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw denied();
        }
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot validate Mini App authentication", e);
        }
    }

    private static ApiException denied() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Открой приложение заново из Telegram.");
    }
}
