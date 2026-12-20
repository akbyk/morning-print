package io.github.akbyk.morningprint.game;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * Proving Grounds settings ({@code game.*} in application.yml). The game's balance numbers live
 * under {@code game.rules} and bind onto {@link io.github.akbyk.morningprint.game.engine.GameConfig}.
 * Secrets come from environment variables.
 *
 * @param enabled  off until the database is set up; the newspaper works either way
 * @param projects Todoist project name -> the stat its tasks train
 * @param labels   Todoist label name -> stat (checked before the project)
 */
@ConfigurationProperties("game")
public record GameProperties(
        boolean enabled,
        Database database,
        Calendar calendar,
        Telegram telegram,
        Mqtt mqtt,
        Print print,
        Map<String, String> projects,
        Map<String, String> labels
) {

    /** @param url Neon's connection string (postgresql://...) or a jdbc: URL */
    public record Database(String url, String username, String password) {}

    /**
     * @param id                 the Dungeon calendar's ID (Google Calendar → Settings → Integrate calendar)
     * @param serviceAccountJson the service account key file's JSON, or base64 of it
     * @param lookaheadDays      how far ahead to read events
     */
    public record Calendar(String id, String serviceAccountJson, Integer lookaheadDays) {
        public boolean configured() {
            return id != null && !id.isBlank() && serviceAccountJson != null && !serviceAccountJson.isBlank();
        }
    }

    /**
     * @param botToken      the game bot's token from @BotFather (not the printer bot)
     * @param ownerChatId   your chat id; the bot tells you yours if this is empty
     * @param webhookSecret any random string; Telegram sends it back so the app knows it's Telegram
     * @param publicUrl     the app's public address; Render sets RENDER_EXTERNAL_URL by itself
     */
    public record Telegram(String botToken, Long ownerChatId, String webhookSecret, String publicUrl) {
        public boolean configured() {
            return botToken != null && !botToken.isBlank();
        }

        /**
         * The secret Telegram must send with every webhook call. If none is configured, one is
         * derived from the bot token, so the webhook is never open to strangers.
         */
        public String secret() {
            if (webhookSecret != null && !webhookSecret.isBlank()) return webhookSecret.strip();
            if (!configured()) return null;
            try {
                byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(("proving-grounds-webhook:" + botToken).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return java.util.HexFormat.of().formatHex(h, 0, 20);
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** @param url e.g. ssl://xxxxxxxx.ala.eu-central-1.emqxsl.com:8883 */
    public record Mqtt(String url, String username, String password, String topic, String clientId) {
        public boolean configured() {
            return url != null && !url.isBlank();
        }
    }

    /**
     * @param quietStart       nothing prints from this time...
     * @param quietEnd         ...until this time (held jobs print at the first wake after it)
     * @param photosToTelegram also send each printed slip to Telegram as a picture
     */
    public record Print(String quietStart, String quietEnd, boolean photosToTelegram) {}
}
