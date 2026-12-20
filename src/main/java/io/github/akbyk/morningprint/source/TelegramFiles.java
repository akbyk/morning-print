package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.config.BriefProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Downloads photos people send to the Telegram bot. The ESP32 only passes the photo's file_id;
 * the server fetches the image itself, because a photo is too big to route through the ESP32.
 */
@Component
public class TelegramFiles {

    private final BriefProperties props;
    private final RestClient http = RestClient.create();

    public TelegramFiles(BriefProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.telegram() != null
                && props.telegram().botToken() != null
                && !props.telegram().botToken().isBlank();
    }

    public BufferedImage downloadPhoto(String fileId) {
        if (!isConfigured()) {
            throw new IllegalStateException("TELEGRAM_BOT_TOKEN is not set on the server");
        }
        String token = props.telegram().botToken().trim();

        // Built by hand: the token contains ':' and the file path contains '/', which must stay as they are.
        FileResponse info = http.get()
                .uri(URI.create("https://api.telegram.org/bot" + token + "/getFile?file_id="
                        + URLEncoder.encode(fileId, StandardCharsets.UTF_8)))
                .retrieve()
                .body(FileResponse.class);
        if (info == null || !Boolean.TRUE.equals(info.ok()) || info.result() == null || info.result().filePath() == null) {
            throw new IllegalStateException("Telegram couldn't find that photo");
        }

        byte[] bytes = http.get()
                .uri(URI.create("https://api.telegram.org/file/bot" + token + "/" + info.result().filePath()))
                .retrieve()
                .body(byte[].class);
        try {
            BufferedImage image = bytes == null ? null : ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) throw new IllegalStateException("That file isn't an image I can read");
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FileResponse(Boolean ok, FileInfo result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FileInfo(@JsonProperty("file_path") String filePath) {}
}
