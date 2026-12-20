package io.github.akbyk.morningprint.game.store;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Turns the connection string Neon shows ({@code postgresql://user:pass@host/db?sslmode=require})
 * into what JDBC wants. A {@code jdbc:postgresql://...} URL passes through unchanged.
 */
public record DatabaseUrl(String jdbcUrl, String username, String password) {

    public static DatabaseUrl parse(String url, String username, String password) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("game.database.url is empty");
        String u = url.strip();
        if (u.startsWith("jdbc:")) return new DatabaseUrl(u, blankToNull(username), blankToNull(password));
        if (!u.startsWith("postgres://") && !u.startsWith("postgresql://")) {
            throw new IllegalArgumentException("Expected a postgresql:// or jdbc:postgresql:// URL");
        }
        URI uri = URI.create(u.replaceFirst("^postgres(ql)?://", "http://"));
        String user = blankToNull(username);
        String pass = blankToNull(password);
        String info = uri.getRawUserInfo();
        if (info != null) {
            int colon = info.indexOf(':');
            if (user == null) user = decode(colon < 0 ? info : info.substring(0, colon));
            if (pass == null && colon >= 0) pass = decode(info.substring(colon + 1));
        }
        StringBuilder jdbc = new StringBuilder("jdbc:postgresql://").append(uri.getHost());
        if (uri.getPort() > 0) jdbc.append(':').append(uri.getPort());
        jdbc.append(uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/postgres" : uri.getRawPath());
        // Keep sslmode; drop libpq-only options such as channel_binding that JDBC doesn't know.
        String sslmode = "require";
        if (uri.getRawQuery() != null) {
            for (String kv : uri.getRawQuery().split("&")) {
                if (kv.startsWith("sslmode=")) sslmode = kv.substring(8);
            }
        }
        jdbc.append("?sslmode=").append(sslmode);
        return new DatabaseUrl(jdbc.toString(), user, pass);
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
