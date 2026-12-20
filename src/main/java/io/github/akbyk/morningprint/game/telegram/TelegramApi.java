package io.github.akbyk.morningprint.game.telegram;

import io.github.akbyk.morningprint.game.GameProperties;
import io.github.akbyk.morningprint.game.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The few Telegram Bot API calls the game bot needs. Every call is best-effort and logged on failure. */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class TelegramApi {

    private static final Logger log = LoggerFactory.getLogger(TelegramApi.class);

    private final GameProperties props;
    private final RestClient http = RestClient.create();

    public TelegramApi(GameProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.telegram() != null && props.telegram().configured();
    }

    /** One inline keyboard button. */
    public record Button(String text, String data) {}

    /** Sends a message; returns its message id, or null if it failed. */
    public Long send(long chatId, String text, List<List<Button>> keyboard) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("text", text);
        body.put("link_preview_options", Map.of("is_disabled", true));
        if (keyboard != null) body.put("reply_markup", markup(keyboard));
        Json.Node r = call("sendMessage", body);
        return r.get("result").get("message_id").asLong();
    }

    public Long send(long chatId, String text) {
        return send(chatId, text, null);
    }

    public void edit(long chatId, long messageId, String text, List<List<Button>> keyboard) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("message_id", messageId);
        body.put("text", text);
        if (keyboard != null) body.put("reply_markup", markup(keyboard));
        call("editMessageText", body);
    }

    public void answerCallback(String callbackId, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("callback_query_id", callbackId);
        if (text != null) body.put("text", text);
        call("answerCallbackQuery", body);
    }

    public void sendPhoto(long chatId, byte[] png, String caption) {
        if (!isConfigured()) return;
        try {
            MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
            form.add("chat_id", String.valueOf(chatId));
            if (caption != null) form.add("caption", caption);
            form.add("photo", new ByteArrayResource(png) {
                @Override
                public String getFilename() {
                    return "slip.png";
                }
            });
            http.post()
                    .uri(url("sendPhoto"))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("Telegram sendPhoto failed: {}", e.getMessage());
        }
    }

    /** Points Telegram at this app's webhook, with the secret it must send back. */
    public void setWebhook(String url, String secret) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        if (secret != null && !secret.isBlank()) body.put("secret_token", secret);
        body.put("allowed_updates", List.of("message", "callback_query"));
        body.put("max_connections", 4);
        Json.Node r = call("setWebhook", body);
        log.info("Telegram webhook set to {}: {}", url, r.get("description").text("?"));
    }

    public void setCommands(List<String[]> commands) {
        List<Map<String, String>> list = commands.stream()
                .map(c -> Map.of("command", c[0], "description", c[1])).toList();
        call("setMyCommands", Map.of("commands", list));
    }

    /** For the setup check: the bot's own profile. */
    public Json.Node getMe() {
        return call("getMe", Map.of()).get("result");
    }

    /** For the setup check: where Telegram sends updates, and the last error it saw. */
    public Json.Node webhookInfo() {
        return call("getWebhookInfo", Map.of()).get("result");
    }

    private static Map<String, Object> markup(List<List<Button>> keyboard) {
        List<List<Map<String, String>>> rows = keyboard.stream()
                .map(row -> row.stream().map(b -> Map.of("text", b.text(), "callback_data", b.data())).toList())
                .toList();
        return Map.of("inline_keyboard", rows);
    }

    private Json.Node call(String method, Map<String, Object> body) {
        if (!isConfigured()) return new Json.Node(null);
        try {
            String r = http.post()
                    .uri(url(method))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Json.write(body))
                    .retrieve()
                    .body(String.class);
            return Json.parse(r == null ? "{}" : r);
        } catch (Exception e) {
            log.warn("Telegram {} failed: {}", method, e.getMessage());
            return new Json.Node(null);
        }
    }

    private String url(String method) {
        return "https://api.telegram.org/bot" + props.telegram().botToken() + "/" + method;
    }
}
