package org.example.careeragent.search;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public final class UrlNormalizer {
    private static final Set<String> TRACKING = Set.of("gclid", "fbclid", "yclid", "ysclid");
    private UrlNormalizer() {}

    public static String normalize(String value) {
        if (value == null || value.length() > 4000) throw new IllegalArgumentException("Invalid URL");
        var uri = URI.create(value.strip()).normalize();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || uri.getUserInfo() != null
                || !host.contains(".") || host.contains(":") || host.matches("[0-9.]+")
                || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")
                || (uri.getPort() != -1 && uri.getPort() != 443 && uri.getPort() != 80)) {
            throw new IllegalArgumentException("Only public HTTP(S) page URLs are supported");
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        String query = uri.getRawQuery() == null ? "" : Arrays.stream(uri.getRawQuery().split("&"))
                .filter(part -> !isTracking(part)).collect(Collectors.joining("&"));
        boolean defaultPort = uri.getPort() == -1 || (scheme.equals("https") && uri.getPort() == 443)
                || (scheme.equals("http") && uri.getPort() == 80);
        return scheme + "://" + host + (defaultPort ? "" : ":" + uri.getPort()) + path
                + (query.isEmpty() ? "" : "?" + query);
    }

    public static String id(String normalizedUrl) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalizedUrl.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isTracking(String part) {
        String name = URLDecoder.decode(part.split("=", 2)[0], StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return name.startsWith("utm_") || TRACKING.contains(name);
    }
}
