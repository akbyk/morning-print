package io.github.akbyk.morningprint.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Keeps your calendar and tasks private when the app runs on a public URL.
 * Every request except /health and the game bot's webhook needs the shared token, either as the X-Brief-Token header
 * (what the ESP32 sends) or as ?token=... (handy for opening /preview.png in a browser).
 */
@Component
public class TokenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TokenFilter.class);

    private final byte[] expected;

    public TokenFilter(BriefProperties props) {
        String token = props.security() == null ? null : props.security().token();
        this.expected = token == null || token.isBlank() ? null : token.getBytes(StandardCharsets.UTF_8);
        if (expected == null) {
            log.warn("brief.security.token is not set: every endpoint is open. "
                    + "Fine on your home network, not on a public cloud URL.");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        // The game bot's webhook is checked with Telegram's own secret header (see GameController).
        return expected == null || "/health".equals(path) || "/game/telegram".equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader("X-Brief-Token");
        if (given == null) given = request.getParameter("token");
        if (given != null && MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8))) {
            chain.doFilter(request, response);
            return;
        }
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Missing or wrong token");
    }
}
